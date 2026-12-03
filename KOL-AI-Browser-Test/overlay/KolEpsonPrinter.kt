package io.github.sparkcyf.voicesipagent.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import java.net.URL
import java.net.HttpURLConnection
import javax.xml.parsers.DocumentBuilderFactory
import java.io.ByteArrayInputStream

internal object KolEpsonPrinter {
    fun isLocalIp(ip:String):Boolean {
        val s=ip.split(".");if(s.size!=4||s.any{!it.matches(Regex("0|[1-9][0-9]{0,2}"))})return false
        val v=s.map{it.toInt()};if(v.any{it !in 0..255}||v[3] in setOf(0,255))return false
        return v[0]==10||v[0]==192&&v[1]==168||v[0]==172&&v[1] in 16..31
    }
    data class Chunk(val height:Int,val data:ByteArray)
    data class Raster(val chunks:List<Chunk>){
        val height=chunks.sumOf{it.height}
        init{require(chunks.isNotEmpty()&&chunks.size<=32&&height in 1..3200&&chunks.all{it.height in 1..320&&it.data.size==72*it.height})}
        fun preview():Bitmap{
            val image=Bitmap.createBitmap(576,height,Bitmap.Config.ARGB_8888)
            val row=IntArray(576);var y=0
            for(c in chunks)for(r in 0 until c.height){for(x in 0 until 576)row[x]=if((c.data[r*72+x/8].toInt() and (128 shr (x%8)))!=0)Color.BLACK else Color.WHITE;image.setPixels(row,0,576,0,y++,576,1)}
            return image
        }
    }
    fun parseRaster(a:org.json.JSONArray):Raster {
        require(a.length() in 1..32)
        var total=0
        return Raster((0 until a.length()).map{i->val o=a.getJSONObject(i);val h=o.getInt("height");require(h in 1..320);total+=h;require(total<=3200);val s=o.getString("data");require(s.length<=30720);val b=Base64.decode(s,Base64.NO_WRAP);require(b.size==h*72);Chunk(h,b)})
    }
    fun print(title:String,receipt:String,font:Int,ip:String="192.168.1.25",protocol:String="https"):String {
        require(isLocalIp(ip)&&protocol in setOf("http","https"))
        require(protocol!="http"||ip=="192.168.1.25"){"HTTP yalnızca 192.168.1.25 için izinli"}
        require(receipt.isNotBlank()&&receipt.length<=6000&&font in 22..36)
        val width=576
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=font.toFloat();typeface=Typeface.MONOSPACE}
        val wrapped=mutableListOf<String>()
        fun wrap(line:String){
            var rest=line
            if(rest.isEmpty()){wrapped.add("");return}
            while(paint.measureText(rest)>width-24){
                val cut=paint.breakText(rest,true,(width-24).toFloat(),null).coerceAtLeast(1)
                val split=rest.lastIndexOf(' ',cut-1).takeIf{it>0}?:cut
                wrapped.add(rest.substring(0,split));rest=rest.substring(split).trimStart()
            }
            wrapped.add(rest)
        }
        wrap(title);wrap("TELEFONBESTILLING");wrap("")
        receipt.lines().forEach(::wrap)
        val step=font+9;val height=(wrapped.size+2)*step
        require(height in 1..3200)
        val bmp=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bmp);canvas.drawColor(Color.WHITE)
        wrapped.forEachIndexed{i,line->canvas.drawText(line,12f,((i+1)*step).toFloat(),paint)}
        val pixels=IntArray(width);val bytes=ByteArray(width/8*height)
        for(y in 0 until height){
            bmp.getPixels(pixels,0,width,0,y,width,1)
            for(x in 0 until width){if(Color.red(pixels[x])<150){val index=y*(width/8)+x/8;bytes[index]=(bytes[index].toInt() or (128 shr (x%8))).toByte()}}
        }
        bmp.recycle()
        val chunks=(0 until height step 320).map{y->val h=minOf(320,height-y);Chunk(h,bytes.copyOfRange(y*72,(y+h)*72))}
        return send(Raster(chunks),ip,protocol)
    }
    fun send(raster:Raster,ip:String,protocol:String):String{
        require(isLocalIp(ip)&&protocol in setOf("http","https"))
        require(protocol!="http"||ip=="192.168.1.25"){"HTTP yalnızca 192.168.1.25 için izinli"}
        val images=raster.chunks.joinToString(""){c->
            """<image width="576" height="${c.height}" color="color_1" mode="mono" align="center">${Base64.encodeToString(c.data,Base64.NO_WRAP)}</image>"""
        }
        val xml="""<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><epos-print xmlns="http://www.epson-pos.com/schemas/2011/03/epos-print">$images<cut type="feed"/></epos-print></s:Body></s:Envelope>"""
        val conn=URL(protocol+"://"+ip+"/cgi-bin/epos/service.cgi?devid=local_printer&timeout=10000").openConnection() as HttpURLConnection
        try{
            conn.instanceFollowRedirects=false;conn.connectTimeout=5000;conn.readTimeout=15000;conn.requestMethod="POST";conn.doOutput=true
            conn.setRequestProperty("Content-Type","text/xml; charset=utf-8");conn.setRequestProperty("SOAPAction","\"\"")
            val data=xml.toByteArray(Charsets.UTF_8);conn.setFixedLengthStreamingMode(data.size)
            conn.outputStream.use{it.write(data)}
            val status=conn.responseCode
            if(status!=200)return "Epson HTTP "+status+" • fişi kontrol et"
            val raw=conn.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val b=ByteArray(2048);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=65536);out.write(b,0,n)};out.toByteArray()}
            val factory=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true;setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);setFeature("http://xml.org/sax/features/external-general-entities",false);setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
            val doc=factory.newDocumentBuilder().parse(ByteArrayInputStream(raw));val nodes=doc.getElementsByTagNameNS("*","response")
            require(nodes.length==1)
            val result=nodes.item(0) as org.w3c.dom.Element
            return if(result.getAttribute("success") in setOf("true","1"))"Epson yazdırmayı onayladı" else "Epson: "+result.getAttribute("code").take(80)+" • fişi kontrol et"
        }catch(e:javax.net.ssl.SSLHandshakeException){return "Epson HTTPS sertifikası güvenilir değil. Geçerli sertifika veya yerel HTTP kullan; fişi kontrol et."}catch(e:java.net.SocketTimeoutException){return "Epson zaman aşımı • yeniden denemeden önce fişi kontrol et"}catch(e:java.io.IOException){return "Epson bağlantı hatası: "+(e.message?:e.javaClass.simpleName).take(160)+" • fişi kontrol et"}finally{conn.disconnect()}
    }
}
