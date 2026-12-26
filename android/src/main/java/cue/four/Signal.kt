package cue.four

import kotlin.math.*

val defaults=intArrayOf(12,-54,210,25,180,3,145,60)
data class Point(val rms:Double,val peak:Double)
fun measure(samples:ShortArray,start:Int,end:Int):Point {
    var sum=0.0
    var peak=0.0
    for(i in start until end){
        val x=samples[i]/32768.0
        sum+=x*x
        peak=max(peak,abs(x))
    }
    return Point(sqrt(sum/max(1,end-start)),peak)
}
fun db(rms:Double)=20*log10(max(.00001,rms))
class Envelope {
    private var floor=-75.0
    private var level=0.0
    fun step(p:Point,s:IntArray):Int {
        val input=db(p.rms)
        floor+=(input.coerceIn(-85.0,-38.0)-floor)*(1-exp(-10.0/if(input<floor)140 else 1400))
        val above=input-max(s[1].toDouble(),floor+7)
        val x=tanh((.9*p.rms+.1*p.peak)*10.0.pow(s[0]/20.0))
        val target=(above/8).coerceIn(0.0,1.0)*x.pow(1.0/s[5])
        level+=(target-level)*(1-exp(-10.0/if(target>level)s[3] else s[4]))
        return (s[2]*level).roundToInt()
    }
}
fun script(text:String,s:IntArray):IntArray {
    val beat=6000.0/s[6]
    val out=ArrayList<Int>()
    val vowels=Regex("[aeiouyà-ö]+",RegexOption.IGNORE_CASE)
    for(m in Regex("""[\p{L}\p{N}'’]+|[^\s]""").findAll(text)){
        val w=m.value
        if(w.none{it.isLetterOrDigit()}){
            repeat((beat*if(w.first() in ".!?…")1.25 else .48).roundToInt()){out.add(0)}
            continue
        }
        val syll=vowels.findAll(w.replace(Regex("[eE]$"),"")).count().takeIf{it>0}?:ceil(w.length/4.0).toInt()
        val len=max(4,(beat*(.27+.27*syll+.042*w.length)).roundToInt())
        repeat(len){
            val t=PI*it/len
            val x=sin(t).pow(.7)*(.62+.38*sin(t*syll).pow(2))*min(1.0,.52+w.length*.045+if(w==w.uppercase()).3 else 0.0)
            out.add((x*s[2]).roundToInt())
        }
        repeat((.17*beat).roundToInt()){out.add(0)}
    }
    return out.toIntArray()
}
fun effect(i:Int,t:Double)=when(i){
    1->.5-.5*cos(PI*t/2)
    2->max(0.0,sin(PI*t*1.5)).pow(2)
    3->min(1.0,t/3)
    4->max(0.0,1-t/3)
    else->1.0
}
