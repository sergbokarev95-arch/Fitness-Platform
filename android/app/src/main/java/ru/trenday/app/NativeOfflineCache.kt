package ru.trenday.app
import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONArray
import org.json.JSONObject

/** Cache only authorized calendar and request GETs. No password or invitation data. */
internal object NativeOfflineCache {
    const val maxAge=24*60*60*1000L
    private var store:NativeTokenStore?=null
    private var network:ConnectivityManager?=null
    @Synchronized fun init(context:Context){store=NativeTokenStore(context.applicationContext);network=context.getSystemService(ConnectivityManager::class.java)}
    fun disconnected():Boolean=try{network?.let{it.activeNetwork==null}?:false}catch(_:Exception){false}
    fun fresh(at:Long,now:Long)=at>0&&now>=at&&now-at<maxAge
    private fun read(token:String)=store?.loadOffline(token)?.let{JSONObject(it)}
    @Synchronized fun load(token:String):JSONObject?=try{
        val value=read(token);val now=System.currentTimeMillis()
        if(value!=null&&fresh(value.optLong("verifiedAt"),now)){
            val entries=value.getJSONObject("entries")
            for(id in entries.keys().asSequence().toList()){
                val group=entries.getJSONObject(id)
                for(kind in listOf("calendar","requests"))if(!fresh(group.optJSONObject(kind)?.optLong("at")?:0,now))group.remove(kind)
                if(group.length()==0)entries.remove(id)
            }
            value
        }else{store?.clearOffline(token);null}
    }catch(_:Exception){null}
    fun account(snapshot:JSONObject):NativeAccount=NativeAccount(snapshot.getString("uid"),snapshot.optString("name"),"",snapshot.getJSONArray("groups").objects().map{NativeGroup(it.getString("id"),it.getString("name"),it.getString("role"))},false)
    @Synchronized fun clear(token:String){try{store?.clearOffline(token)}catch(_:Exception){}}
    @Synchronized fun verified(token:String,account:NativeAccount){
        try{
            val old=load(token)?.takeIf{it.optString("uid")==account.id}
            val entries=old?.optJSONObject("entries")?:JSONObject()
            val oldGroups=old?.optJSONArray("groups")?.objects().orEmpty().associateBy{it.optString("id")}
            val allowed=account.groups.associateBy{it.id}
            for(id in entries.keys().asSequence().toList())if(allowed[id]?.role==null||oldGroups[id]?.optString("role")!=allowed[id]?.role)entries.remove(id)
            val groups=JSONArray(account.groups.map{JSONObject().put("id",it.id).put("name",it.name).put("role",it.role)})
            val value=JSONObject().put("uid",account.id).put("name",account.name).put("verifiedAt",System.currentTimeMillis()).put("groups",groups).put("entries",entries)
            value.put("lastGroup",old?.optString("lastGroup")?:"")
            store?.saveOffline(token,value.toString())
        }catch(_:Exception){clear(token)}
    }
    @Synchronized fun put(token:String,id:String,kind:String,data:JSONObject){
        try{
            if(kind !in listOf("calendar","requests"))return
            val value=load(token)?:return
            val group=value.getJSONArray("groups").objects().firstOrNull{it.optString("id")==id}?:return
            if(group.optString("role")!=data.optString("role"))return
            val entries=value.getJSONObject("entries")
            val target=entries.optJSONObject(id)?:JSONObject()
            val cached=if(kind=="calendar")JSONObject(data.toString()).apply{
                remove("attendance");remove("diaryCredits");remove("replacementClients")
                optJSONArray("days")?.objects().orEmpty().forEach{day->
                    day.optJSONArray("sessions")?.objects().orEmpty().forEach{it.remove("attendanceStatus");it.remove("paidMinor")}
                }
            }else data
            target.put(kind,JSONObject().put("at",System.currentTimeMillis()).put("data",cached))
            entries.put(id,target);value.put("lastGroup",id)
            while(entries.length()>8){
                val oldest=entries.keys().asSequence().filter{it!=id}.minByOrNull{k->
                    val item=entries.getJSONObject(k)
                    maxOf(item.optJSONObject("calendar")?.optLong("at")?:0,item.optJSONObject("requests")?.optLong("at")?:0)
                }?:break
                entries.remove(oldest)
            }
            store?.saveOffline(token,value.toString())
        }catch(_:Exception){}
    }
    @Synchronized fun forgetGroup(token:String,id:String){
        try{val value=read(token)?:return;value.getJSONObject("entries").remove(id);store?.saveOffline(token,value.toString())}catch(_:Exception){}
    }
}

