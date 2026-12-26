package cue.four

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.*

class Clip(val pcm:ShortArray,val rate:Int,val title:String){
    val points=Array(ceil(pcm.size*100.0/rate).toInt()){i->
        measure(pcm,(i.toLong()*rate/100).toInt(),min(pcm.size,((i+1L)*rate/100).toInt()))
    }
}
fun decode(ctx:Context,uri:Uri?,res:Int,title:String):Clip{
    val ex=MediaExtractor()
    var codec:MediaCodec?=null
    try {
        if(uri!=null)ex.setDataSource(ctx,uri,null)
        else ctx.resources.openRawResourceFd(res).use{ex.setDataSource(it.fileDescriptor,it.startOffset,it.length)}
        val index=(0 until ex.trackCount).first{ex.getTrackFormat(it).getString("mime")?.startsWith("audio/")==true}
        ex.selectTrack(index)
        val fmt=ex.getTrackFormat(index)
        val dec=MediaCodec.createDecoderByType(fmt.getString("mime")!!)
        codec=dec
        dec.configure(fmt,null,null,0)
        dec.start()
        val info=MediaCodec.BufferInfo()
        var rate=fmt.getInteger("sample-rate")
        var channels=fmt.getInteger("channel-count")
        var float=false
        var pcm=ShortArray(65536)
        var count=0
        var eos=false
        val timeout=now()+30000
        while(true){
            check(now()<timeout)
            if(!eos){
                val i=dec.dequeueInputBuffer(5000)
                if(i>=0){
                    val n=ex.readSampleData(dec.getInputBuffer(i)!!,0)
                    eos=n<0
                    dec.queueInputBuffer(i,0,max(0,n),max(0L,ex.sampleTime),if(eos)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if(!eos)ex.advance()
                }
            }
            val j=dec.dequeueOutputBuffer(info,5000)
            if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                val f=dec.outputFormat
                rate=f.getInteger("sample-rate")
                channels=f.getInteger("channel-count")
                float=f.containsKey("pcm-encoding") && f.getInteger("pcm-encoding")==AudioFormat.ENCODING_PCM_FLOAT
            }
            if(j>=0){
                val b=dec.getOutputBuffer(j)!!.order(ByteOrder.LITTLE_ENDIAN)
                val stride=channels*(if(float)4 else 2)
                val frames=info.size/stride
                require(count+frames<=min(rate*120,6000000))
                if(count+frames>pcm.size)pcm=pcm.copyOf(max(count+frames,pcm.size*2))
                repeat(frames){
                    val offset=info.offset+stride*it
                    pcm[count++]=if(float)(b.getFloat(offset).coerceIn(-1f,1f)*32767).toInt().toShort() else b.getShort(offset)
                }
                dec.releaseOutputBuffer(j,false)
                if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
            }
        }
        require(count>0)
        return Clip(pcm.copyOf(count),rate,title)
    }finally{codec?.release();ex.release()}
}
class Player(val clip:Clip,val offset:Int){
    private val track=AudioTrack.Builder()
        .setAudioFormat(AudioFormat.Builder().setSampleRate(clip.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(max(clip.rate/2,AudioTrack.getMinBufferSize(clip.rate,4,2))).build()
    @Volatile private var done=false
    @Volatile var failed=false
    init{
        track.play()
        thread{
            var i=(offset*clip.rate/100)
            while(!done && i<clip.pcm.size){
                val n=track.write(clip.pcm,i,min(4096,clip.pcm.size-i))
                if(n<=0){failed=true;break}
                i+=n
            }
        }
    }
    fun position():Int{
        val frames=track.playbackHeadPosition
        return if(frames+offset*clip.rate/100>=clip.pcm.size)clip.points.size else offset+frames*100/clip.rate
    }
    fun stop(){done=true;track.pause();track.flush();track.release()}
}

@Suppress("MissingPermission")
class Capture(val recording:Boolean,val signal:(Point)->Unit,val finish:(Clip?)->Unit){
    @Volatile var running=true
    init{
        thread{
            var mic:AudioRecord?=null
            val result=runCatching{
                val rate=16000
                val input=AudioRecord(MediaRecorder.AudioSource.MIC,rate,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,max(4096,AudioRecord.getMinBufferSize(rate,16,2)))
                mic=input
                val buffer=ShortArray(160)
                val data=if(recording)ShortArray(rate*120) else null
                var n=0
                input.startRecording()
                check(input.recordingState==AudioRecord.RECORDSTATE_RECORDING)
                while(running && (data==null || n<data.size)){
                    val len=input.read(buffer,0,buffer.size)
                    check(len>0)
                    signal(measure(buffer,0,len))
                    if(data!=null){
                        val size=min(len,data.size-n)
                        buffer.copyInto(data,n,0,size)
                        n+=size
                    }
                }
                if(n>0)Clip(data!!.copyOf(n),rate,"Recording") else null
            }
            mic?.release()
            finish(result.getOrNull())
        }
    }
}
