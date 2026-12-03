package io.github.sparkcyf.voicesipagent.app
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.roundToInt

internal class KolAudioJitter {
    private var buffer=ShortArray(0)
    private var offset=0.0
    private var ratio=1.0
    fun reset(){buffer=ShortArray(0);offset=0.0;ratio=1.0}
    fun read(queue:ArrayBlockingQueue<ByteArray>,target:Int):ShortArray? {
        // Adjust clock only gently, so short scheduling bursts don't become audible pitch jumps.
        val occupancy=queue.size+(buffer.size-offset)/480.0
        val desired=(1.0+(occupancy-target-2)*0.0004).coerceIn(0.995,1.005)
        ratio+=(desired-ratio)*0.05
        val needed=(offset+479*ratio).toInt()+2
        while(buffer.size<needed){
            val packet=queue.poll()?:return null
            if(packet.size!=KolPcm.BYTES)return null
            buffer+=KolPcm.decode(packet,480)
        }
        val out=ShortArray(480){i->
            val pos=offset+i*ratio;val idx=pos.toInt();val a=buffer[idx].toDouble();val b=buffer[idx+1].toDouble()
            (a+(b-a)*(pos-idx)).roundToInt().coerceIn(-32768,32767).toShort()
        }
        val next=offset+480*ratio
        val used=next.toInt().coerceAtMost(buffer.size)
        buffer=buffer.copyOfRange(used,buffer.size);offset=next-used
        return out
    }
}
