package io.github.sparkcyf.voicesipagent.app
import android.content.Context
internal object KolAudioPolicy{
    data class Options(val mode:String="adaptive",val frames:Int=12,val gain:Int=100)
    fun resolve(ctx:Context,c:KolExtensionConfig.Config):Options{
        val p=ctx.getSharedPreferences("kol_audio_v3",Context.MODE_PRIVATE)
        val m=p.getString("mode","remote")?:"remote"
        return if(m=="remote")Options(c.audioMode,c.outputBufferFrames,c.outputGain) else Options(m,p.getInt("frames",12).coerceIn(4,24),p.getInt("gain",100).coerceIn(50,150))
    }
    fun set(ctx:Context,mode:String,frames:Int,gain:Int){
        require(KolExtensionConfig.idle()&&mode in setOf("remote","direct","standard","adaptive")&&frames in 4..24&&gain in 50..150)
        check(ctx.getSharedPreferences("kol_audio_v3",Context.MODE_PRIVATE).edit().putString("mode",mode).putInt("frames",frames).putInt("gain",gain).commit())
    }
}
