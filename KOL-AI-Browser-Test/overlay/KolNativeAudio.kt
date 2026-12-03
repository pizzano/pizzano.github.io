package io.github.sparkcyf.voicesipagent.app
internal object KolNativeAudio {
 init{System.loadLibrary("kolpcm")}
 external fun create():Long
 external fun destroy(h:Long)
 external fun offer(h:Long,b:ByteArray):Boolean
 external fun read(h:Long,target:Int):ShortArray?
 external fun size(h:Long):Int
 external fun clear(h:Long)
}
internal class KolNativeRing{
 private var handle=KolNativeAudio.create()
 @Synchronized fun offer(b:ByteArray)=handle!=0L&&KolNativeAudio.offer(handle,b)
 @Synchronized fun read(target:Int)=if(handle==0L)null else KolNativeAudio.read(handle,target)
 @Synchronized fun size()=if(handle==0L)0 else KolNativeAudio.size(handle)
 @Synchronized fun clear(){if(handle!=0L)KolNativeAudio.clear(handle)}
 @Synchronized fun close(){if(handle!=0L){KolNativeAudio.destroy(handle);handle=0L}}
}
