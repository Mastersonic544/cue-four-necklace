#include <Arduino.h>
#include <BLEDevice.h>
#include <BLE2902.h>
#include <Preferences.h>
#include <driver/gpio.h>
#include <esp_bt.h>
#include <esp_gap_ble_api.h>
#include <esp_system.h>
#include <mbedtls/md.h>
#include "pair.h"

static const char serviceId[]="ce040001-0bfe-4470-a56d-bf8a329cef04";
static const char commandId[]="ce040002-0bfe-4470-a56d-bf8a329cef04";
static const char statusId[]="ce040003-0bfe-4470-a56d-bf8a329cef04";
static Preferences prefs;
static BLECharacteristic *statusChar;
static BLEServer *server;
static SemaphoreHandle_t lock;
static uint8_t challenge[12], limit=64;
static uint32_t sequence, last;
static bool connected, armed, advertise;
static bool pwmAttached;
static uint8_t currentOutput;
static bool outputInitialized;
static esp_bd_addr_t peerAddress;
static bool connectionProfileKnown;
static bool requestedActive;
static TaskHandle_t loopTask;
static constexpr esp_power_level_t radioPower=ESP_PWR_LVL_N6;

static void wakeLoop(){
  if(loopTask) xTaskNotifyGive(loopTask);
}

// The phone gets a responsive connection during output and a longer interval while idle.
// Zero peripheral latency keeps the first cue responsive after an idle period.
static void updateConnectionProfile(bool active){
  esp_ble_conn_update_params_t params={};
  memcpy(params.bda,peerAddress,sizeof(params.bda));
  params.min_int=active?12:40; // 15 ms / 50 ms
  params.max_int=active?24:56; // 30 ms / 70 ms
  params.latency=0;
  params.timeout=400; // 4 seconds for RF supervision; application blackout remains 500 ms.
  esp_err_t result=esp_ble_gap_update_conn_params(&params);
  if(result==ESP_OK){
    connectionProfileKnown=true;
    requestedActive=active;
  }
}
static constexpr uint8_t ledPin=4;
static bool signFrame(uint8_t domain,const uint8_t *data,uint8_t *hash){
  uint8_t input[19]={domain};
  memcpy(input+1,challenge,12);
  memcpy(input+13,data,6);
  return mbedtls_md_hmac(mbedtls_md_info_from_type(MBEDTLS_MD_SHA256),
    (const uint8_t*)PAIR_KEY,64,input,sizeof(input),hash)==0;
}
static void setOutput(uint8_t output){
  if(outputInitialized && output==currentOutput) return;
  currentOutput=output;
  outputInitialized=true;
  if(output==0){
    if(pwmAttached){
      ledcWrite(0,0);
      ledcDetachPin(ledPin);
      pwmAttached=false;
    }
    pinMode(ledPin,OUTPUT);
    digitalWrite(ledPin,LOW);
    gpio_set_direction(GPIO_NUM_4,GPIO_MODE_INPUT_OUTPUT);
    return;
  }
  if(!pwmAttached){
    ledcAttachPin(ledPin,0);
    pwmAttached=true;
  }
  ledcWrite(0,output);
}
static void dark(){
  setOutput(0);
  armed=false;
}
class Link : public BLEServerCallbacks {
  void onConnect(BLEServer*, esp_ble_gatts_cb_param_t *param) override {
    memcpy(peerAddress,param->connect.remote_bda,sizeof(peerAddress));
    connectionProfileKnown=false;
    // Apply the low transmit level to this connection as well as advertising.
    esp_ble_tx_power_set(ESP_BLE_PWR_TYPE_CONN_HDL0,radioPower);
    xSemaphoreTake(lock,portMAX_DELAY);
    dark();
    esp_fill_random(challenge,sizeof(challenge));
    statusChar->setValue(challenge,sizeof(challenge));
    sequence=0;
    last=millis();
    connected=true;
    xSemaphoreGive(lock);
    wakeLoop();
  }
  void onDisconnect(BLEServer*) override {
    xSemaphoreTake(lock,portMAX_DELAY);
    connected=false;
    dark();
    advertise=true;
    xSemaphoreGive(lock);
    wakeLoop();
  }
};
class Command : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) override {
    auto msg=c->getValue();
    if(msg.size()!=18)return;
    const auto p=(const uint8_t*)msg.data();
    uint32_t seq=0;
    for(int i=0;i<4;i++)seq=(seq<<8)|p[i];
    uint8_t hash[32], diff=0;
    if(!signFrame(0,p,hash))return;
    for(int i=0;i<12;i++)diff|=hash[i]^p[i+6];
    if(diff||p[4]>3)return;
    xSemaphoreTake(lock,portMAX_DELAY);
    if(!connected||seq<=sequence||(armed && millis()-last>=500)){
      xSemaphoreGive(lock);
      return;
    }
    sequence=seq;
    last=millis();
    uint8_t output=0;
    if(p[4]==1){
      output=min(limit,p[5]);
      setOutput(output);
      armed=true;
    }else{
      dark();
      if(p[4]==2 && prefs.putUChar("ble-limit",p[5])==1) limit=p[5];
    }
    if(!connectionProfileKnown || requestedActive!=armed) updateConnectionProfile(armed);
    uint8_t reply[18];
    memcpy(reply,p,4);
    reply[4]=output;
    reply[5]=limit;
    xSemaphoreGive(lock);
    wakeLoop();
    if(p[4]==3){ESP.restart();return;}
    if(signFrame(1,reply,hash)){
      memcpy(reply+6,hash,12);
      statusChar->setValue(reply,sizeof(reply));
      statusChar->notify();
    }
  }
};
void setup(){
  loopTask=xTaskGetCurrentTaskHandle();
  pinMode(ledPin,OUTPUT);
  digitalWrite(ledPin,LOW);
  // Keep the APB clock at 80 MHz for BLE and PWM while halving CPU frequency.
  setCpuFrequencyMhz(80);
  ledcSetup(0,5000,8);
  ledcWrite(0,0);
  dark();
  Serial.begin(115200);
  lock=xSemaphoreCreateMutex();
  if(!lock||!prefs.begin("cue-four",false))return;
  // Carry forward the previous board cap, without using any network settings.
  struct Profile {char name[33],pwd[65]; uint32_t time; uint8_t priority;};
  struct Legacy {Profile profiles[5]; uint8_t cap;} old={};
  if(prefs.getBytesLength("networks-v2")==sizeof(old) &&
     prefs.getBytes("networks-v2",&old,sizeof(old))==sizeof(old))limit=old.cap;
  limit=prefs.getUChar("ble-limit",limit);
  BLEDevice::init("Cue 04");
  esp_ble_tx_power_set(ESP_BLE_PWR_TYPE_DEFAULT,radioPower);
  esp_ble_tx_power_set(ESP_BLE_PWR_TYPE_ADV,radioPower);
#if defined(CONFIG_BT_CTRL_MODEM_SLEEP)
  esp_bt_sleep_enable();
#endif
  server=BLEDevice::createServer();
  server->setCallbacks(new Link);
  auto service=server->createService(serviceId);
  auto command=service->createCharacteristic(commandId,BLECharacteristic::PROPERTY_WRITE);
  command->setCallbacks(new Command);
  statusChar=service->createCharacteristic(statusId,BLECharacteristic::PROPERTY_READ|BLECharacteristic::PROPERTY_NOTIFY);
  statusChar->addDescriptor(new BLE2902());
  service->start();
  auto ad=BLEDevice::getAdvertising();
  ad->addServiceUUID(serviceId);
  ad->setScanResponse(true);
  ad->setMinInterval(480); // 300 ms, units of 0.625 ms
  ad->setMaxInterval(800); // 500 ms
  BLEDevice::startAdvertising();
}
void loop(){
  if(!server){delay(100);return;}
  if(Serial.available() && Serial.read()=='?'){
    xSemaphoreTake(lock,portMAX_DELAY);
    Serial.printf("Cue 04 BLE v1.2 | CPU %u MHz | ADV %d dBm | GPIO4 duty %u | pin level %d | cap %u | connected %d | reset %d | heap %u\n",
      getCpuFrequencyMhz(),-24+3*(int)esp_ble_tx_power_get(ESP_BLE_PWR_TYPE_ADV),currentOutput,gpio_get_level(GPIO_NUM_4),limit,connected,(int)esp_reset_reason(),ESP.getFreeHeap());
    xSemaphoreGive(lock);
  }
  xSemaphoreTake(lock,portMAX_DELAY);
  uint32_t elapsed=millis()-last;
  uint32_t timeout=armed?500u:10000u;
  bool expired=connected && elapsed>=timeout;
  if(expired){dark();connected=false;}
  bool restart=advertise;
  advertise=false;
  // A packet or link callback wakes this task immediately. Otherwise sleep until
  // the watchdog deadline or a periodic USB diagnostic check.
  uint32_t waitMs=100;
  if(connected && !expired) waitMs=min(waitMs,timeout-elapsed);
  xSemaphoreGive(lock);
  if(expired)server->disconnect(server->getConnId());
  if(restart)BLEDevice::startAdvertising();
  ulTaskNotifyTake(pdTRUE,pdMS_TO_TICKS(waitMs));
}
