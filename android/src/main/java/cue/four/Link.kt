@file:Suppress("DEPRECATION", "MissingPermission")
package cue.four

import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private fun id(n:Int)=UUID.fromString("ce04000$n-0bfe-4470-a56d-bf8a329cef04")
fun now()=SystemClock.elapsedRealtime()

// All transport state lives on the main looper. Never queue a stream of stale levels.
class Link(val ctx:Context,val lost:(String)->Unit):BluetoothGattCallback(){
    private val handler=Handler(Looper.getMainLooper())
    private var gatt:BluetoothGatt?=null
    private var scanner:BluetoothLeScanner?=null
    private var scan:ScanCallback?=null
    private lateinit var tx:BluetoothGattCharacteristic
    private lateinit var rx:BluetoothGattCharacteristic
    private var nonce=byteArrayOf()
    private val mac by lazy {
        Mac.getInstance("HmacSHA256").apply{
            init(SecretKeySpec(BuildConfig.PAIR.toByteArray(),"HmacSHA256"))
        }
    }
    var state="Preview"
        private set
    var ready=false
        private set
    var cap=0
    var echo=0
    var delayMs=0L
    private var seq=0
    private var sent=0L
    private var deadline=0L
    private var writing=false
    private var waiting=false
    private var pending:Int?=null
    private var operation=0
    private var argument=0
    var notice=""
    fun close(){
        val old=gatt
        gatt=null
        stopScan()
        runCatching{old?.disconnect()}
        runCatching{old?.close()}
        ready=false
        waiting=false
        writing=false
        pending=null
        seq=0
        deadline=0
        state="Preview"
        notice=""
    }
    private fun fail(reason:String){
        close()
        lost(reason)
    }
    private fun stopScan(){
        scan?.let{runCatching{scanner?.stopScan(it)}}
        scan=null
        scanner=null
    }
    fun connect(){
        close()
        if(BuildConfig.PAIR.isEmpty()){
            fail("This build supports local preview. Configure a pairing key for Bluetooth.")
            return
        }
        state="Scanning…"
        deadline=now()+12000
        val callback=object:ScanCallback(){
            override fun onScanFailed(errorCode:Int){
                if(scan===this)fail("Scan failed ($errorCode). Retry in a moment.")
            }
            override fun onScanResult(type:Int,result:ScanResult){
                if(scan!==this)return
                stopScan()
                state="Linking…"
                deadline=now()+15000
                runCatching{
                    gatt=result.device.connectGatt(ctx,false,this@Link,BluetoothDevice.TRANSPORT_LE)
                }.onFailure{fail("Could not open Bluetooth")}
            }
        }
        scan=callback
        runCatching{
            scanner=ctx.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
            checkNotNull(scanner).startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(id(1))).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback)
        }.onFailure{fail("Enable Bluetooth and allow nearby devices")}
    }
    private fun dispatch(g:BluetoothGatt, action:()->Unit){
        handler.post{ if(g===gatt)runCatching(action).onFailure{fail(it.message ?: "Bluetooth error. Reconnect.")} }
    }
    override fun onConnectionStateChange(g:BluetoothGatt,s:Int,newState:Int)=dispatch(g){
        check(s==0 && newState==BluetoothProfile.STATE_CONNECTED){"Bluetooth disconnected ($s). Reconnect."}
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        check(g.discoverServices()){"Service discovery could not start"}
    }
    override fun onServicesDiscovered(g:BluetoothGatt,s:Int)=dispatch(g){
        check(s==0)
        val service=checkNotNull(g.getService(id(1)))
        tx=checkNotNull(service.getCharacteristic(id(2)))
        rx=checkNotNull(service.getCharacteristic(id(3)))
        check(g.readCharacteristic(rx))
    }
    override fun onCharacteristicRead(g:BluetoothGatt,c:BluetoothGattCharacteristic,s:Int){
        val data=c.value?.clone()
        dispatch(g){
            check(s==0 && data?.size==12)
            nonce=data!!
            check(g.setCharacteristicNotification(rx,true))
            val d=rx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            d.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            check(g.writeDescriptor(d))
        }
    }
    override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,s:Int)=dispatch(g){
        check(s==0)
        send(0,0)
    }
    override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,s:Int)=dispatch(g){
        check(s==0)
        writing=false
    }
    private fun tag(domain:Byte,data:ByteArray):ByteArray{
        mac.update(domain)
        mac.update(nonce)
        mac.update(data,0,6)
        return mac.doFinal().copyOf(12)
    }
    override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){
        val data=c.value?.clone()?:return
        dispatch(g){
            check(data.size==18 && MessageDigest.isEqual(tag(1,data),data.copyOfRange(6,18)))
            if(ByteBuffer.wrap(data).int==seq && waiting){
                waiting=false
                echo=data[4].toInt() and 255
                cap=data[5].toInt() and 255
                if(operation==2)notice=if(cap==argument)"Saved board limit · $cap" else "Save failed"
                delayMs=now()-sent
                ready=true
                deadline=0
                state="Cue 04"
            }
        }
    }
    private fun send(op:Int,value:Int){
        val g=gatt?:return
        operation=op
        argument=value
        val data=ByteBuffer.allocate(6).putInt(++seq).put(op.toByte()).put(value.toByte()).array()
        tx.value=data+tag(0,data)
        sent=now()
        waiting=true
        writing=true
        if(!runCatching{g.writeCharacteristic(tx)}.getOrDefault(false))fail("Write failed. Reconnect.")
    }
    fun control(op:Int=0,value:Int=0){
        if(ready) pending=op*256+value
    }
    fun tick(value:Int?,time:Long){
        if(deadline!=0L && time>=deadline)return fail("Cue 04 unavailable. Check power and Bluetooth.")
        if(writing||waiting){
            if(time-sent>if(!ready && operation==0) 3000 else 450)fail(if(operation==3)"Restart requested" else "No response · output stopped")
            return
        }
        if(!ready)return
        val next=pending
        when {
            next!=null->{pending=null;send(next/256,next%256)}
            value!=null->send(1,value)
            time-sent>=2500->send(0,0)
        }
    }
}
