package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.WebView

internal object KolSingleScreenHost {
 @Volatile var attached=false
}
internal class KolInlineCall(private val ctx:Context,private val host:FrameLayout):AutoCloseable{
 private val handler=Handler(Looper.getMainLooper())
 private var own:KolBrowserBus.Session?=null
 private var bridge:KolDigitalMicHarness?=null
 private var greeting:KolVoiceGreeting?=null
 private var lastGreeting=0L
 private var coldRetried=false
 private var attachedAt=0L
 private var wake:android.os.PowerManager.WakeLock?=null
 private var closed=false
 private val listener:()->Unit={handler.post{handler.removeCallbacks(task);handler.post(task)};Unit}
 private val task:Runnable=object:Runnable{
  override fun run(){
   if(closed)return
   val s=KolBrowserBus.session
   if(own!==s){release();own=s;coldRetried=false;attachedAt=0}
   if(s==null){
    KolWarmBrowser.ensure(ctx)
    KolWarmBrowser.peek()?.let{show(it)}
   }else if(s.answered){
    if(bridge==null&&attachedAt==0L){
     attachedAt=SystemClock.elapsedRealtime()
     val w=KolWarmBrowser.take(ctx)
     attach(s,w)
    }
    val b=bridge
    if(b!=null){
     if(b.rendererGone||s.disclosurePlayed&&!s.voiceReady&&s.warm&&SystemClock.elapsedRealtime()-attachedAt>15000L){
      if(!coldRetried){coldRetried=true;b.close();bridge=null;greeting=null;s.transferAllowed=false;attach(s,null)}else KolBrowserBus.finish(s)
     }else{
      if(!s.transferAllowed)b.whenPageVisible{
       if(!closed&&own===s&&KolBrowserBus.session===s){b.preparePage();if(s.disclosurePlayed){s.input.clear();s.nativeAudio.clear();s.transferAllowed=true;b.retryMic()}}
      }
      val now=SystemClock.elapsedRealtime()
      if(s.voiceReady&&s.outputReadySinceMs>0&&now-s.outputReadySinceMs>=s.remoteConfig.greetingDelayMs&&now-lastGreeting>=300){
       lastGreeting=now
       if(greeting==null)greeting=KolVoiceGreeting(ctx,s,b.web)
       greeting?.tick()
       greeting?.let{s.greetingDetail=it.status}
      }
      // Physical call leg owns the final hangup after both audio directions are quiet.
     }
    }
   }
   handler.postDelayed(this,if(s==null)1000L else if(s.voiceReady)500L else 100L)
  }
 }
 init{KolSingleScreenHost.attached=true;KolBrowserBus.observe(listener);handler.post(task)}
 private fun show(w:WebView){
  if(w.parent===host)return
  (w.parent as? ViewGroup)?.removeView(w)
  host.removeAllViews()
  host.addView(w,FrameLayout.LayoutParams(-1,-1))
  w.alpha=1f
 }
 private fun attach(s:KolBrowserBus.Session,w:WebView?){
  s.warm=w!=null
  runCatching{KolDigitalMicHarness(ctx,s,w)}.onSuccess{
   bridge=it;show(it.web)
   if(wake==null)wake=runCatching{(ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"KOL:InlineCall").apply{setReferenceCounted(false);acquire(11*60*1000L)}}.getOrNull()
  }.onFailure{
   runCatching{w?.destroy()}
   if(w!=null&&!coldRetried){coldRetried=true;attach(s,null)}else s.browserDetail="WebView: "+it.javaClass.simpleName
  }
 }
 private fun release(){
  bridge?.close();bridge=null;greeting=null;lastGreeting=0L
  wake?.let{if(it.isHeld)it.release()};wake=null
 }
 override fun close(){closed=true;KolBrowserBus.unobserve(listener);KolSingleScreenHost.attached=false;handler.removeCallbacksAndMessages(null);release();KolWarmBrowser.clear();host.removeAllViews()}
}
