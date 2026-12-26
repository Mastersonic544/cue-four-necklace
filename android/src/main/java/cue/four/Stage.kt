package cue.four

import android.graphics.*
import android.view.*
import kotlin.math.*

fun color(hex:String)=Color.parseColor("#$hex")
val mint=color("69FFBD")
val dim=color("92ADAC")
val ink=color("071012")
val white=color("E9F8F6")
val panel=color("101D21")

class Stage(val app:MainActivity):View(app){
    private val brass=LinearGradient(90f,0f,98f,0f,intArrayOf(color("80572E"),color("FFE7AE"),color("AC7533")),null,Shader.TileMode.CLAMP)
    private val bounds=RectF(52f,22f,136f,143.2f)
    val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        c.scale(width/340f,height/154f)
        p.style=Paint.Style.FILL
        p.shader=RadialGradient(102f,80f,145f,color("123733"),panel,Shader.TileMode.CLAMP)
        c.drawRoundRect(0f,0f,340f,154f,18f,18f,p)
        p.shader=null
        p.color=color("315151")
        for(i in 1..16)for(j in 1..9)c.drawCircle(11f*i,9f+12f*j,.65f,p)
        val a=app.value/255f
        p.shader=RadialGradient(94f,80f,92f,mint,0x0020FF99,Shader.TileMode.CLAMP)
        p.alpha=(sqrt(a)*150).toInt()
        c.drawCircle(94f,80f,92f,p)
        p.alpha=255
        p.shader=null
        p.style=Paint.Style.STROKE
        val path=Path().apply{moveTo(3f,-5f);quadTo(72f,18f,94f,18f);quadTo(116f,18f,185f,-5f)}
        p.strokeWidth=2.8f
        p.color=color("8E693B")
        c.drawPath(path,p)
        p.pathEffect=DashPathEffect(floatArrayOf(1.2f,1.7f),0f)
        p.color=color("EFCC95")
        p.strokeWidth=2f
        c.drawPath(path,p)
        p.pathEffect=null
        p.style=Paint.Style.FILL
        p.shader=brass
        c.drawRoundRect(90f,8f,98f,32f,4f,4f,p)
        p.shader=null
        p.isFilterBitmap=true
        c.drawBitmap(app.unlit,null,bounds,p)
        p.alpha=(sqrt(a)*255).toInt()
        c.drawBitmap(app.lit,null,bounds,p)
        p.alpha=255
        p.typeface=Typeface.MONOSPACE
        p.textSize=10f
        p.color=dim
        c.drawText("LED OUTPUT",201f,34f,p)
        p.color=mint
        p.textSize=46f
        c.drawText(app.value.toString().padStart(3,'0'),198f,81f,p)
        p.textSize=11f
        p.color=dim
        c.drawText("/ 255",286f,80f,p)
        repeat(24){p.color=if(it<24*a)mint else color("294147");c.drawRect(202f+5*it,94f,205f+5*it,104f,p)}
        p.color=if(app.active)mint else dim
        c.drawText(if(app.active)"● ACTIVE" else "○ STANDBY",201f,131f,p)
    }
}
class Scope(val app:MainActivity):View(app){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        val h=height.toFloat()
        val live=app.mode==0||app.capture!=null
        val curve=app.curve
        val peaks=app.clip?.points
        val n=if(live)app.history.size else curve.size
        p.strokeWidth=2f
        p.color=color("304B4A")
        c.drawLine(0f,h/2,width.toFloat(),h/2,p)
        if(n==0)return
        val steps=min(width/5,n)
        p.strokeWidth=width.toFloat()/steps*.6f
        val path=Path()
        for(i in 0 until steps){
            val x=i*width.toFloat()/steps
            var amp=0f
            var led=0
            for(j in i*n/steps until (i+1)*n/steps){
                if(live)amp=max(amp,app.history[j])
                else{
                    led=max(led,curve[j])
                    if(app.mode==1 && peaks!=null && j<peaks.size)amp=max(amp,peaks[j].peak.toFloat())
                }
            }
            p.color=if(live)mint else color("397971")
            val d=max(1f,h*.46f*min(1f,amp))
            c.drawLine(x,h/2-d,x,h/2+d,p)
            val y=h*.96f-led*h*.92f/255
            if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
        }
        if(!live){
            p.strokeWidth=4f
            p.style=Paint.Style.STROKE
            p.color=mint
            c.drawPath(path,p)
            p.color=white
            val x=app.position*width.toFloat()/n
            c.drawLine(x,0f,x,h,p)
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(app.mode==0||app.capture!=null)return false
        parent.requestDisallowInterceptTouchEvent(true)
        if(e.action==MotionEvent.ACTION_UP)app.seek((e.x/width).coerceIn(0f,1f))
        return true
    }
}
