package cue.four

import org.junit.Test
import org.junit.Assert.*
import kotlin.math.roundToInt

class SignalTest {
    @Test fun defaultConstant() {
        assertEquals(126,(defaults[2]*defaults[7]*effect(0,0.0)/100).roundToInt())
    }
    @Test fun effectShapes() {
        assertEquals(1.0,effect(1,2.0),.001)
        assertEquals(0.0,effect(1,4.0),.001)
        assertEquals(1.0,effect(2,1.0/3),.001)
        assertEquals(.5,effect(3,1.5),.001)
        assertEquals(0.0,effect(4,3.5),.001)
        for(i in 0..4)for(t in 0..1000)assertTrue(effect(i,t*.01) in 0.0..1.0)
    }
    @Test fun textTiming() {
        val plain=script("go",defaults)
        assertTrue(script("GO",defaults).max()>plain.max())
        assertTrue(script("go!",defaults).size>plain.size)
        assertTrue(script("go",defaults.clone().apply{this[6]=240}).size<plain.size)
        assertTrue(script("",defaults).isEmpty())
    }
    @Test fun silenceAndRelease() {
        val env=Envelope()
        val silence=Point(0.0,0.0)
        assertEquals(0,env.step(silence,defaults))
        repeat(50){assertTrue(env.step(Point(1.0,1.0),defaults) in 1..210)}
        repeat(200){env.step(silence,defaults)}
        assertEquals(0,env.step(silence,defaults))
    }
    @Test fun signedSamples() {
        val p=measure(shortArrayOf(-32768,0),0,2)
        assertEquals(1.0,p.peak,0.0)
        assertEquals(.7071,p.rms,.0001)
    }
}
