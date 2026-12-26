@file:Suppress("DEPRECATION")
package cue.four

import android.app.*
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.os.*
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.*
import android.content.res.ColorStateList
import android.view.*
import android.widget.*
import android.text.*
import android.Manifest.permission.*
import kotlin.concurrent.thread
import kotlin.math.*

class MainActivity:Activity(){
    val unlit by lazy { android.graphics.BitmapFactory.decodeResource(resources,R.drawable.pendant0) }
    val lit by lazy { android.graphics.BitmapFactory.decodeResource(resources,R.drawable.pendant1) }
    private lateinit var link:Link
    private var target=0 // preview, simulator, BLE
    var mode=0
    var active=false
    var value=0
    var position=0
    var curve=IntArray(0)
    var clip:Clip?=null
    var capture:Capture?=null
    val history=FloatArray(160)
    private var player:Player?=null
    private var start=0L
    private var muted=false
    private var loading=false
    private var dialogue=""
    private var kind=0
    private val s=defaults.clone()
    private var meter=-100
    private var cut=false
    private var sim=0
    private var lastRx=0L
    private var message=""
    private var pendingMic=-1
    private var visible=false
    private val timer=Handler(Looper.getMainLooper())
    private lateinit var body:LinearLayout
    private lateinit var device:TextView
    private lateinit var status:TextView
    private lateinit var stage:Stage
    private lateinit var scope:Scope
    private lateinit var clock:TextView
    private lateinit var scroll:ScrollView
    private val red=color("FF8893")
    private val modes=listOf("Live mic","Recorded","Text","Manual")
    private val effects=listOf("Constant","Breathing","Pulse","Fade in","Fade out")

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        link=Link(this){reason->target=0;stop();message=reason;render()}
        val root=column()
        root.setBackgroundColor(ink)
        root.setOnApplyWindowInsetsListener{v,i->
            v.setPadding(dp(14),i.systemWindowInsetTop,dp(14),i.systemWindowInsetBottom)
            i
        }
        root.row(64){
            val brand=label("CUE 04",20,white,true)
            brand.letterSpacing=.08f
            add(brand,1f)
            device=button("Connect",false){devices()}
            add(device,1.14f)
            add(button("Blackout",false){stop();message="Blackout · Output stopped";render()}.apply{
                setTextColor(red);background=shape(color("311D24"),12,color("69343D"))
            },1.1f)
        }
        body=column()
        scroll=ScrollView(this).apply{addView(body);isVerticalScrollBarEnabled=false}
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        render()
    }
    override fun onResume(){super.onResume();visible=true;timer.post(tick)}
    override fun onPause(){
        visible=false
        timer.removeCallbacks(tick)
        stop()
        if(target==2)link.tick(null,now())
        render()
        super.onPause()
    }
    override fun onStop(){
        if(target==2){link.close();target=0;message="Disconnected · Tap Connect to resume"}
        super.onStop()
    }
    private fun stop(){
        active=false
        value=0
        capture?.running=false
        capture=null
        player?.stop()
        player=null
        sim=0
        link.control()
        link.notice=""
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun compute(){
        val env=Envelope()
        curve=when(mode){
            1->clip?.points?.let{points->IntArray(points.size){env.step(points[it],s)}}?:IntArray(0)
            2->script(dialogue,s)
            else->IntArray(0)
        }
        position=position.coerceAtMost(curve.size)
        scope.invalidate()
    }
    private fun play(){
        if(active){stop();render();return}
        link.notice=""
        if(loading||capture!=null||cut||target==2&&!link.ready)return
        message=""
        if(mode==0){mic();return}
        if(mode!=3 && curve.isEmpty()){
            message=if(mode==1)"Choose a cue, record or import audio" else "Enter dialogue to play"
            return
        }
        if(position>=curve.size)position=0
        if(mode==1&&!muted){
            try{player=Player(clip!!,position)}
            catch(e:Exception){message="Audio unavailable · Try LED only";return}
        }
        start=now()-if(mode==3)0L else position*10L
        active=true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
    }
    fun seek(f:Float){
        if(curve.isEmpty()||capture!=null)return
        val was=active
        stop()
        position=(curve.size*f).toInt().coerceAtMost(curve.lastIndex)
        if(was)play() else render()
    }
    private fun mic(){
        if(checkSelfPermission(RECORD_AUDIO)!=0){
            pendingMic=mode
            requestPermissions(arrayOf(RECORD_AUDIO),1)
            return
        }
        if(capture!=null||active||loading||cut||target==2&&!link.ready)return
        message=""
        val recording=mode==1
        active=!recording
        start=now()
        history.fill(0f)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val env=Envelope()
        lateinit var session:Capture
        session=Capture(recording,{p->runOnUiThread{
            if(capture===session){
                history.copyInto(history,0,1)
                history[history.lastIndex]=p.peak.toFloat()*4
                meter=db(p.rms).roundToInt()
                if(active)value=env.step(p,s)
            }
        }},{result->runOnUiThread{
            if(capture===session || (recording && capture==null && mode==1 && !loading && !active)){
                stop()
                if(result!=null){clip=result;position=0;compute();message="Recording ready"}
                else message="Microphone unavailable"
                render()
            }
        }})
        capture=session
        render()
    }
    private fun load(uri:android.net.Uri?,res:Int,title:String){
        if(loading||active||capture!=null)return
        loading=true
        message="Decoding $title…"
        render()
        thread{
            val result=runCatching{decode(this,uri,res,title)}.getOrNull()
            runOnUiThread{
                loading=false
                if(result==null)message="Use a supported audio clip up to 2 minutes"
                else{clip=result;position=0;compute();message=""}
                render()
            }
        }
    }
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request==7&&result==RESULT_OK)data?.data?.let{load(it,0,"Imported audio")}
        if(request==8){
            if(result==RESULT_OK)connect()
            else{message="Bluetooth is off · Enable it to connect";render()}
        }
    }
    private fun connect(){
        val perms=if(Build.VERSION.SDK_INT>=31)arrayOf(BLUETOOTH_SCAN,BLUETOOTH_CONNECT) else arrayOf(ACCESS_FINE_LOCATION)
        if(perms.any{checkSelfPermission(it)!=0}){requestPermissions(perms,2);return}
        val adapter=getSystemService(BluetoothManager::class.java).adapter
        if(adapter==null){message="Bluetooth unavailable on this phone";render();return}
        if(!adapter.isEnabled){
            message="Turn on Bluetooth to connect"
            render()
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),8)
            return
        }
        stop();target=2;cut=false;message=""
        link.connect()
        render()
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,names,results)
        if(results.isEmpty()||results.any{it!=0}){message="Permission denied · Check app settings";return}
        if(code==2)connect() else if(code==1 && pendingMic==mode){
            pendingMic=-1
            mic()
        }
    }
    private fun devices(){
        stop();render()
        val options=mutableListOf("Connect via Bluetooth","Screen preview","Virtual ESP32")
        if(link.ready)options.addAll(listOf("Board limit · "+link.cap,"Restart necklace"))
        if(target==1)options.addAll(listOf(if(cut)"Resume data" else "Drop frames","Reconnect simulator"))
        AlertDialog.Builder(this).setTitle("Output device").setItems(options.toTypedArray()){_,index->
            when {
                index<=2->{
                    link.close();target=0;cut=false;message=""
                    if(index==0)connect() else target=index-1
                }
                target==1->{
                    cut=index==3&&!cut
                    sim=0
                    message=if(cut)"Data paused" else "Simulator ready"
                }
                index==3->{
                    val input=EditText(this).apply{inputType=2;setText(link.cap.toString())}
                    AlertDialog.Builder(this).setTitle("Board limit  ·  0–255").setView(input)
                        .setPositiveButton("Save"){_,_->
                            val n=input.text.toString().toIntOrNull()
                            if(n!=null&&n in 0..255 && link.ready)link.control(2,n)
                            else message="Check connection and limit"
                        }.setNegativeButton("Cancel",null).show()
                }
                else->link.control(3)
            }
            render()
        }.setNegativeButton("Cancel",null).show()
    }
    private val tick=object:Runnable{
        override fun run(){
            if(!visible)return
            val time=now()
            if(active){
                when(mode){
                    3->value=(s[2]*s[7]*effect(kind,(time-start)/1000.0)/100).roundToInt()
                    1,2->{
                        position=player?.position()?:((time-start)/10).toInt()
                        if(position>=curve.size||player?.failed==true){
                            if(player?.failed==true)message="Audio stopped"
                            stop();position=0;render()
                        }else value=curve[position]
                    }
                }
            }
            if(target==2)link.tick(if(active)value else null,time)
            if(target==1){
                if(!cut){sim=value;lastRx=time}
                else if(time-lastRx>=500&&active){stop();sim=0;message="Watchdog · 500 ms blackout";render()}
            }
            val badge=when(target){2->link.state;1->"Virtual";else->"Connect"}
            if(device.text!=badge)device.text=badge
            val detail=when(target){
                2->if(link.ready)"BLE   •   RX ${link.echo}   /   ${link.cap} max   •   ${link.delayMs} ms echo" else "Looking for Cue 04…"
                1->"Virtual ESP32   •   RX $sim   •   "+if(cut)"Data paused" else "Online"
                else->"Local preview   •   No device commands"
            }
            val currentStatus=if(link.notice.isNotEmpty())link.notice else message.ifEmpty{detail}
            if(status.text!=currentStatus)status.text=currentStatus
            val currentClock=when{
                mode==0->if(active)"$meter dBFS" else "Mic off"
                capture!=null->format(((time-start)/10).toInt())
                else->format(position)+"  /  "+format(curve.size)
            }
            if(clock.text!=currentClock)clock.text=currentClock
            if(active||capture!=null){
                stage.invalidate()
                scope.invalidate()
            }
            timer.postDelayed(this,if(active||capture!=null||target==2)25 else 100)
        }
    }
    private fun format(n:Int)="%d:%02d.%d".format(n/6000,n/100%60,n/10%10)

    private fun dp(n:Int)=(resources.displayMetrics.density*n).roundToInt()
    private fun shape(fill:Int,r:Int=16,line:Int=fill)=GradientDrawable().apply{
        setColor(fill);cornerRadius=dp(r).toFloat();setStroke(dp(1),line)
    }
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun label(t:String,size:Int=13,col:Int=dim,bold:Boolean=false)=TextView(this).apply{
        text=t;textSize=size.toFloat();setTextColor(col)
        gravity=Gravity.CENTER_VERTICAL
        if(bold)typeface=Typeface.DEFAULT_BOLD
    }
    private fun button(t:String,selected:Boolean=false,action:()->Unit)=label(t,13,if(selected)ink else white,true).apply{
        background=if(selected)shape(mint,12) else shape(color("18292D"),12,color("273C40"))
        gravity=Gravity.CENTER
        isFocusable=true
        setOnClickListener{action()}
        setOnTouchListener{v,event->v.alpha=if(event.action==0).65f else 1f;false}
    }
    private fun LinearLayout.add(v:View,w:Float=1f){
        addView(v,LinearLayout.LayoutParams(0,-1,w).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
    }
    private fun LinearLayout.block(v:View,h:Int){
        addView(v,LinearLayout.LayoutParams(-1,dp(h)))
    }
    private fun LinearLayout.row(h:Int,build:LinearLayout.()->Unit){
        block(LinearLayout(this@MainActivity).apply(build),h)
    }
    private fun LinearLayout.card(build:LinearLayout.()->Unit){
        addView(column().apply{
            background=shape(panel,18,color("1E3136"))
            setPadding(dp(11),dp(9),dp(11),dp(12))
            build()
        },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
    }
    private fun LinearLayout.slider(i:Int){
        val name=listOf("Sensitivity","Noise gate","Max brightness","Attack","Release","Compression","Speaking speed","Level")[i]
        val lo=intArrayOf(0,-80,0,1,20,1,70,0)[i]
        val hi=intArrayOf(36,-20,255,150,800,8,240,100)[i]
        val unit=listOf(" dB"," dB",""," ms"," ms",":1"," wpm","%")[i]
        val read=label(s[i].toString()+unit,13,mint,true).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL}
        row(51){
            add(label(name,12,white),1.35f)
            add(SeekBar(this@MainActivity).apply{
                contentDescription=name
                max=hi-lo;progress=s[i]-lo
                progressTintList=ColorStateList.valueOf(mint);thumbTintList=progressTintList
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(bar:SeekBar){}
                    override fun onStopTrackingTouch(bar:SeekBar){}
                    override fun onProgressChanged(bar:SeekBar,n:Int,user:Boolean){
                        s[i]=lo+n;read.text=s[i].toString()+unit;compute()
                    }
                })
            },2.1f)
            add(read,.85f)
        }
    }
    private fun render(){
        body.removeAllViews()
        stage=Stage(this)
        scope=Scope(this)
        clock=label("",12,mint).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL}
        status=label("",13,dim).apply{gravity=Gravity.CENTER}
        body.block(stage,154)
        body.block(status,41)
        body.row(52){
            modes.forEachIndexed{i,name->add(button(name,i==mode){
                if(mode!=i){stop();mode=i;position=0;message="";compute();render();scroll.scrollTo(0,0)}
            },if(i==1)1.22f else 1f)}
        }
        body.card{
            if(mode==3){
                block(label("LIGHT EFFECT",11,dim,true),29)
                listOf(0..2,3..4).forEach{group->row(50){
                    for(i in group)add(button(effects[i],kind==i){kind=i;start=now();render()})
                }}
                slider(7)
            }else{
                if(mode==2){
                    block(EditText(this@MainActivity).apply{
                        setText(dialogue);setTextColor(white);textSize=15f
                        hint="Enter dialogue. Use CAPS for emphasis.";setHintTextColor(dim)
                        filters=arrayOf(InputFilter.LengthFilter(3000));isEnabled=!active
                        addTextChangedListener(object:TextWatcher{
                            override fun beforeTextChanged(t:CharSequence?,a:Int,b:Int,c:Int){}
                            override fun onTextChanged(t:CharSequence?,a:Int,b:Int,c:Int){}
                            override fun afterTextChanged(t:Editable?){dialogue=t.toString();position=0;compute()}
                        })
                    },88)
                }
                row(32){
                    add(label(when(mode){0->"INPUT LEVEL";1->if(capture!=null)"Recording" else clip?.title?:"AUDIO / LED";else->"TEXT RHYTHM"},12,white,true))
                    add(clock)
                }
                block(scope,72)
                if(mode==1){
                    val bundledCues=(1..6).mapNotNull { number ->
                        val id=resources.getIdentifier("cue$number", "raw", packageName)
                        if(id==0)null else number to id
                    }
                    if(bundledCues.isNotEmpty()){
                        block(label("DIALOGUE CUES",11,dim,true),26)
                        row(48){
                            bundledCues.forEach { (number,id) ->
                                val title="Cue 0$number"
                                add(button("0$number",clip?.title==title){load(null,id,title)})
                            }
                        }
                    }
                    row(50){
                        add(button(if(capture!=null)"Stop" else "Record"){if(capture!=null){stop();render()}else mic()})
                        add(button("Import"){
                            if(!loading&&!active&&capture==null)startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"),7)
                        })
                        add(button(if(muted)"LED only" else "Audio on"){
                            if(!active){muted=!muted;render()}
                        })
                    }
                }
            }
            row(56){
                if(mode==1||mode==2)add(button("Restart"){seek(0f)})
                val title=if(active){if(mode==1||mode==2)"Pause" else "Stop"}else when(mode){
                    0->"Start mic";3->"Run effect";else->"Play"
                }
                add(button(title,true){play()},2f)
            }
        }
        body.card{
            row(44){
                add(label("SIGNAL CONTROLS",11,dim,true),1.6f)
                add(button("Reset"){defaults.copyInto(s);compute();render()})
            }
            val indexes=when(mode){2->listOf(6,2);3->listOf(2);else->listOf(0,1,2,3,4,5)}
            indexes.forEach{slider(it)}
        }
        if(target==1)body.row(56){
            add(button(if(cut)"Resume data" else "Drop frames"){
                cut=!cut
                if(!cut){stop();message=""}
                render()
            })
            add(button("Reconnect"){cut=false;stop();message="Simulator ready";render()})
        }
        body.block(label("CUE 04    /    BLE   •   01",10,dim).apply{gravity=Gravity.CENTER},48)
    }
}
