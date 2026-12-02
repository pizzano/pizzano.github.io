package io.github.sparkcyf.voicesipagent.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue

internal object KolPcm {
    const val RATE=24000
    const val SAMPLES=480
    const val BYTES=960
    fun resample(input:ShortArray,n:Int):ShortArray {
        require(n>0)
        if(input.isEmpty()) return ShortArray(n)
        if(input.size==n) return input.copyOf()
        return ShortArray(n){i->
            val pos=i.toDouble()*input.size/n
            val a=pos.toInt().coerceAtMost(input.lastIndex)
            val b=(a+1).coerceAtMost(input.lastIndex)
            (input[a]+(input[b]-input[a])*(pos-a)).toInt().toShort()
        }
    }
    fun encode(a:ShortArray):ByteArray=ByteBuffer.allocate(BYTES).order(ByteOrder.LITTLE_ENDIAN).apply{
        resample(a,SAMPLES).forEach{putShort(it)}
    }.array()
    fun decode(b:ByteArray,n:Int):ShortArray {
        require(b.size==BYTES)
        val buf=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return resample(ShortArray(SAMPLES){buf.short},n)
    }
    fun tester(raw:String):String? {
        val s=raw.trim().replace(Regex("[ -]"),"")
        return when {
            s.matches(Regex("[0-9]{8}"))->s
            s.matches(Regex("[+]47[0-9]{8}"))->s.takeLast(8)
            s.matches(Regex("0047[0-9]{8}"))->s.takeLast(8)
            else->null
        }
    }
    fun <T> offer(q:ArrayBlockingQueue<T>,v:T){if(!q.offer(v)){q.poll();q.offer(v)}}
}
