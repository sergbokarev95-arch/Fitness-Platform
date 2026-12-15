package ru.trenday.app
import org.json.JSONObject

internal object ChatUnreadCounts{
    fun parse(data:JSONObject):Map<String,Int>{
        val obj=data.optJSONObject("chatUnread")?:return emptyMap()
        return obj.keys().asSequence().mapNotNull{key->
            val value=obj.optLong(key,0).coerceIn(0L,Int.MAX_VALUE.toLong()).toInt()
            if(value>0)key to value else null
        }.toMap()
    }
}
