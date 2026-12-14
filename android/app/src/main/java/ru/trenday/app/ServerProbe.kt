package ru.trenday.app

import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal sealed interface ProbeStatus {
    data object Loading: ProbeStatus
    data object Offline: ProbeStatus
    data class Online(val version:String): ProbeStatus
}

/** Read-only public health check. No user data, cookies, tokens, or redirects. */
internal object ServerProbe {
    private const val base = "https://trenday.ru"
    internal fun parse(health: String, version: String): ProbeStatus {
        return try {
            val h=JSONObject(health)
            val v=JSONObject(version)
            val name=v.getString("version")
            if(h.getString("app")=="TrenDay" && h.getString("status")=="online" &&
                h.getString("database")=="connected" && v.getString("app")=="TrenDay" &&
                name.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")))
                ProbeStatus.Online(name) else ProbeStatus.Offline
        } catch (_:Exception){ProbeStatus.Offline}
    }
    private fun get(path:String):String{
        val conn=URL(base+path).openConnection() as HttpsURLConnection
        try{
            conn.instanceFollowRedirects=false
            conn.connectTimeout=5000
            conn.readTimeout=5000
            conn.useCaches=false
            conn.requestMethod="GET"
            conn.setRequestProperty("Accept","application/json")
            check(conn.responseCode==200)
            return conn.inputStream.use { input ->
                val out=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(1024)
                while(true){
                    val n=input.read(buffer)
                    if(n<0)break
                    check(out.size()+n<=4096)
                    out.write(buffer,0,n)
                }
                out.toString("UTF-8")
            }
        }finally{conn.disconnect()}
    }
    fun check():ProbeStatus=try{parse(get("/api/health"),get("/api/version"))}
        catch(_:Exception){ProbeStatus.Offline}
}
