package ru.trenday.app
import org.json.JSONObject

internal object NativeUiRules {
    const val refreshIntervalMillis=30_000L
    fun shouldLoad(tab:Int,settingsOpen:Boolean)=settingsOpen||tab==0||tab==3
    fun clients(members:List<JSONObject>,accountId:String)=members.filter{
        it.optString("role")=="client"&&it.optString("id")!=accountId
    }
}
