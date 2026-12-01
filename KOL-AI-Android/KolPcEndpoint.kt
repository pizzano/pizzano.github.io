package io.github.sparkcyf.voicesipagent.app

import io.github.sparkcyf.voicesipagent.voice.*
import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

// Isolated diagnostics. No cloud, order dispatch, caller audio archive, or API keys.
internal object KolPcConfig {
    data class Pairing(val host:String, val port:Int, val pin:ByteArray, val token:String, val tester:String)
    @Volatile var pairing:Pairing?=null
        private set
    @Volatile var status="Eşleştirme gerekli"
    fun ready()=pairing!=null
    fun normalizedNumber(raw:String):String? {
        val s=raw.trim().replace(Regex("[ -]"),"")
        return when {
            s.matches(Regex("[0-9]{8}")) -> s
            s.matches(Regex("[+]47[0-9]{8}")) -> s.takeLast(8)
            s.matches(Regex("0047[0-9]{8}")) -> s.takeLast(8)
            else -> null
        }
    }
    private fun privateIp(host:String):Boolean {
        val p=host.split(".").map{it.toIntOrNull()?:return false}
        return p.size==4 && p.all{it in 0..255} &&
            (p[0]==10 || p[0]==192&&p[1]==168 || p[0]==172&&p[1] in 16..31)
    }
    fun configure(code:String, tester:String):Boolean = runCatching {
        val s=code.trim().split("|");require(s.size==3)
        val address=s[0].split(":");require(address.size==2&&privateIp(address[0]))
        val port=address[1].toInt();require(port in 1024..65535)
        require(s[1].matches(Regex("[0-9a-f]{64}")) && s[2].matches(Regex("[0-9a-f]{32}")))
        val n=normalizedNumber(tester)?:error("test number")
        pairing=Pairing(address[0],port,s[1].chunked(2).map{it.toInt(16).toByte()}.toByteArray(),s[2],n)
        status="Eşleştirme hazır; test araması bekleniyor";true
    }.getOrDefault(false)
    fun clear(){pairing=null;status="Eşleştirme gerekli"}
}

internal class KolPcEndpoint(private val pcm:PcmFormat):CallEndpoint,AutoCloseable {
    override val name="kol-pc-test"
    @Volatile private var closed=false
    @Volatile private var active:PcLeg?=null
    override val status get()=EndpointStatus(!closed&&KolPcConfig.ready(),"PC test")
    override fun setIncomingCallHandler(handler:IncomingCallHandler?){}
    override fun addStatusListener(listener:EndpointStatusListener){}
    override fun removeStatusListener(listener:EndpointStatusListener){}
    @Synchronized override fun dial(target:String,caller:Party,line:Int?):CallLeg{
        val config=KolPcConfig.pairing
        val leg=PcLeg(UUID.randomUUID().toString(),target,config)
        // Only an explicitly selected personal test caller. Reject before connecting B,
        // which is the event that causes CallBridge to answer the cellular leg.
        if(closed||config==null||KolPcConfig.normalizedNumber(caller.number.orEmpty())!=config.tester||
            active?.state?.let{it!=LegState.ENDED}==true){
            leg.hangup(HangupCause.UNAVAILABLE);return leg
        }
        active=leg;leg.open();return leg
    }
    @Synchronized override fun close(){closed=true;active?.hangup(HangupCause.NORMAL)}
    private inner class PcLeg(id:String,target:String,private val cfg:KolPcConfig.Pairing?):
        AbstractCallLeg(id,"kol-pc-test",LegDirection.OUTBOUND,Party(target),target){
        private val ended=AtomicBoolean(false)
        private val incoming=ArrayBlockingQueue<ShortArray>(6)
        private val outgoing=ArrayBlockingQueue<ByteArray>(6)
        @Volatile private var socket:Socket?=null
        private fun <T> offer(q:ArrayBlockingQueue<T>,v:T){if(!q.offer(v)){q.poll();q.offer(v)}}
        private val port=object:MediaPort{
            override val format=pcm
            override val isClockSource=false
            override fun setClockListener(listener:FrameClockListener?){}
            override fun readFrame():ShortArray=incoming.poll()?:pcm.silence()
            override fun writeFrame(frame:ShortArray){
                if(ended.get())return
                val buf=ByteBuffer.allocate(960).order(ByteOrder.LITTLE_ENDIAN)
                resample(frame,480).forEach{buf.putShort(it)}
                offer(outgoing,buf.array())
            }
        }
        fun open(){
            transition(LegState.RINGING)
            Thread({
                val c=cfg
                if(c==null){hangup(HangupCause.UNAVAILABLE);return@Thread}
                try {
                    val trust=object:X509TrustManager{
                        override fun getAcceptedIssuers():Array<X509Certificate> = emptyArray()
                        override fun checkClientTrusted(chain:Array<X509Certificate>,authType:String){throw CertificateException("not a server")}
                        override fun checkServerTrusted(chain:Array<X509Certificate>,authType:String){
                            val leaf=chain.firstOrNull()?:throw CertificateException("no server certificate")
                            leaf.checkValidity()
                            val actual=MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                            if(!MessageDigest.isEqual(actual,c.pin))throw CertificateException("pairing pin mismatch")
                        }
                    }
                    val tls=SSLContext.getInstance("TLS").apply{init(null,arrayOf(trust),null)}
                    val raw=Socket();socket=raw
                    if(ended.get()){raw.close();return@Thread}
                    raw.connect(InetSocketAddress(c.host,c.port),5000);raw.soTimeout=5000
                    val s=tls.socketFactory.createSocket(raw,c.host,c.port,true) as SSLSocket
                    socket=s;if(ended.get()){s.close();return@Thread}
                    s.soTimeout=5000
                    s.enabledProtocols=s.supportedProtocols.filter{it=="TLSv1.2"||it=="TLSv1.3"}.toTypedArray()
                    s.startHandshake()
                    val input=DataInputStream(BufferedInputStream(s.getInputStream()))
                    val output=BufferedOutputStream(s.getOutputStream())
                    output.write(("KOLPCM1 "+c.token+"\n").toByteArray(Charsets.US_ASCII));output.flush()
                    val ack=ByteArray(3);input.readFully(ack)
                    if(!ack.contentEquals("OK\n".toByteArray(Charsets.US_ASCII)))throw IOException("pairing rejected")
                    if(ended.get())return@Thread
                    KolPcConfig.status="PC şifreli bağlantı başarılı"
                    if(!transition(LegState.CONNECTED))return@Thread
                    publishMedia(port)
                    val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(175)
                    while(!ended.get()&&System.nanoTime()<deadline){
                        val frame=outgoing.poll(100,TimeUnit.MILLISECONDS)?:continue
                        output.write(frame);output.flush()
                        val data=ByteArray(960);input.readFully(data)
                        val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                        val a=ShortArray(480){b.short}
                        offer(incoming,resample(a,pcm.frameSamples))
                    }
                    hangup(HangupCause.NORMAL)
                }catch(_:Exception){
                    if(!ended.get()){KolPcConfig.status="PC bağlantısı başarısız veya kesildi";hangup(HangupCause.UNAVAILABLE)}
                }finally{runCatching{socket?.close()}}
            },"kol-pc-test").apply{isDaemon=true;start()}
        }
        override fun ring(){}
        override fun answer(){}
        override fun sendDtmf(digit:Char,durationMs:Int){}
        override fun hangup(cause:HangupCause){
            if(!ended.compareAndSet(false,true))return
            runCatching{socket?.close()}
            outgoing.clear();incoming.clear()
            transition(LegState.ENDED,cause)
        }
    }
}
