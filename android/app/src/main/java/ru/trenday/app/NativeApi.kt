package ru.trenday.app

import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal data class NativeGroup(val id:String,val name:String,val role:String)
internal data class NativeAccount(val id:String,val name:String,val email:String,val groups:List<NativeGroup>,val canCreateGroup:Boolean=false)
internal class NativeLogin(val token:String)
internal class NativeFailure(val status:Int,val detail:String?=null): Exception()
internal fun JSONArray.objects():List<JSONObject> = (0 until length()).map { getJSONObject(it) }

internal object NativeApi {
    private const val base="https://trenday.ru/api/native/v1"
    private const val maxResponse=8*1024*1024
    private val tokenPattern=Regex("[A-Za-z0-9_-]{43}")
    fun validToken(value:String)=tokenPattern.matches(value)
    private fun groupId(value:String):String=UUID.fromString(value).toString()
    private fun call(path:String,token:String?=null,body:JSONObject?=null):JSONObject {
        if(NativeOfflineCache.disconnected())throw java.io.IOException("No active network")
        val connection=URL(base+path).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=if(path.endsWith("/chat-preview"))2000 else 10000
            connection.readTimeout=if(path.endsWith("/chat-preview"))2500 else if(path.contains("/chat/wait?"))15000 else 10000
            connection.useCaches=false
            connection.setRequestProperty("Accept","application/json")
            if(token!=null){
                require(validToken(token))
                connection.setRequestProperty("Authorization","Bearer "+token)
            }
            if(body!=null){
                val bytes=body.toString().toByteArray(Charsets.UTF_8)
                require(bytes.size<=if(path.endsWith("/chat/photo")||path.endsWith("/group-profile"))720000 else if(path.endsWith("/requests/submit")||path.endsWith("/programs")||path.endsWith("/training-templates"))32768 else 8192)
                connection.requestMethod="POST"
                connection.doOutput=true
                connection.setRequestProperty("Content-Type","application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }else connection.requestMethod="GET"
            val code=connection.responseCode
            if(code !in 200..299){
                if(token!=null){
                    if(code==401||code==403)NativeOfflineCache.clear(token)
                    else if(code==404&&path.startsWith("/groups/")&&!path.contains("/chat/photo?"))NativeOfflineCache.forgetGroup(token,path.split('/').getOrNull(2).orEmpty())
                }
                val detail=if((path.contains("/calendar/exception")||path.contains("/schedule/")||path.contains("/chat/")||path.endsWith("/attendance")||path.endsWith("/payments")||path.endsWith("/programs")||path.endsWith("/training-templates")||path.endsWith("/exercises"))&&code in listOf(400,409,422,429))runCatching{
                    connection.errorStream?.bufferedReader()?.use{reader->
                        val chars=CharArray(4096)
                        var count=0
                        while(count<chars.size){
                            val n=reader.read(chars,count,chars.size-count)
                            if(n<=0)break
                            count+=n
                        }
                        (JSONObject(String(chars,0,count)).opt("detail") as? String)?.take(240)
                    }
                }.getOrNull() else null
                throw NativeFailure(code,detail)
            }
            check(connection.contentType?.substringBefore(';')?.trim()?.equals("application/json",true)==true)
            check(connection.getHeaderField("Set-Cookie")==null)
            val bytes=connection.inputStream.use { input ->
                val out=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(8192)
                while(true){
                    val n=input.read(buffer)
                    if(n<0)break
                    check(out.size()+n<=maxResponse)
                    out.write(buffer,0,n)
                }
                out.toByteArray()
            }
            return JSONObject(String(bytes,Charsets.UTF_8))
        }finally{connection.disconnect()}
    }
    fun createRecovery(token:String,password:String):String=call("/recovery/create",token,JSONObject().put("password",password)).getString("code").also{check(validToken(it))}
    fun resetRecovery(email:String,code:String,password:String)=call("/recovery/reset",body=JSONObject().put("email",email).put("code",code).put("password",password))
    fun login(email:String,password:String):NativeLogin {
        val data=call("/login",body=JSONObject().put("email",email).put("password",password))
        val token=data.getString("accessToken")
        check(validToken(token))
        return NativeLogin(token)
    }
    internal fun parseAccount(data:JSONObject):NativeAccount {
        val a=data.getJSONObject("account")
        val groups=data.getJSONArray("groups").objects().map {
            val role=it.getString("role")
            check(role=="trainer"||role=="client")
            NativeGroup(groupId(it.getString("id")),it.getString("name"),role)
        }
        check(groups.map{it.id}.distinct().size==groups.size)
        return NativeAccount(groupId(a.getString("id")),a.getString("name"),a.getString("email"),groups,a.getBoolean("canCreateGroup"))
    }
    fun register(body:JSONObject):NativeLogin {
        val token=call("/register",body=body).getString("accessToken")
        check(validToken(token))
        return NativeLogin(token)
    }
    fun updateName(token:String,name:String)=call("/me/name",token,JSONObject().put("name",name)).getJSONObject("account").getString("name")
    fun createGroup(token:String,name:String):String=groupId(call("/groups",token,JSONObject().put("name",name)).getJSONObject("group").getString("id"))
    fun joinGroup(token:String,invite:String):String=groupId(call("/join",token,JSONObject().put("invite",invite)).getString("groupId"))
    fun makeInvitation(token:String,id:String):JSONObject=call("/groups/"+groupId(id)+"/invitations",token,JSONObject())
    fun revokeInvitation(token:String,id:String,inviteId:String){
        check(call("/groups/"+groupId(id)+"/invitations/"+groupId(inviteId)+"/revoke",token,JSONObject()).getBoolean("ok"))
    }
    fun saveGroupProfile(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/group-profile",token,body).getJSONObject("profile")
    fun renameGroup(token:String,id:String,name:String){
        check(call("/groups/"+groupId(id)+"/rename",token,JSONObject().put("name",name)).getBoolean("ok"))
    }
    fun changeMemberStatus(token:String,id:String,memberId:String,action:String){
        check(call("/groups/"+groupId(id)+"/members/"+groupId(memberId)+"/status",token,JSONObject().put("action",action)).getBoolean("ok"))
    }
    fun progress(token:String,id:String,clientId:String?,day:String?=null)=call("/groups/"+groupId(id)+"/progress?"+listOfNotNull(clientId?.let{"clientId="+groupId(it)},day?.let{"day="+java.time.LocalDate.parse(it).toString()}).joinToString("&"),token)
    fun saveProgress(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/progress",token,body)
    fun deployedVersion():String=call("/version").getString("version")
    fun announcements(token:String)=call("/announcements",token)
    fun support(token:String)=call("/support",token)
    fun supportUnread(token:String)=call("/support-unread",token).getInt("unread")
    fun supportSeen(token:String,id:String,revision:Int)=call("/support/"+groupId(id)+"/seen",token,JSONObject().put("revision",revision))
    fun supportDetail(token:String,id:String)=call("/support/"+groupId(id),token)
    fun createSupport(token:String,body:JSONObject)=call("/support",token,body)
    fun replySupport(token:String,id:String,body:JSONObject)=call("/support/"+groupId(id),token,body)
    fun workouts(token:String,id:String,month:String?=null)=call("/groups/"+groupId(id)+"/workouts"+(month?.let{"?month="+java.time.YearMonth.parse(it)}?:""),token)
    fun programs(token:String,id:String,clientId:String?,day:String?=null)=call("/groups/"+groupId(id)+"/programs?"+listOfNotNull(clientId?.let{"clientId="+groupId(it)},day?.let{"day="+java.time.LocalDate.parse(it).toString()}).joinToString("&"),token)
    fun templates(token:String,id:String,body:JSONObject?=null)=call("/groups/"+groupId(id)+"/training-templates",token,body)
    fun saveProgram(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/programs",token,body)
    fun exercises(token:String,id:String)=call("/groups/"+groupId(id)+"/exercises",token)
    fun saveExercise(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/exercises",token,body)
    fun healthForm(token:String,id:String,clientId:String?)=call("/groups/"+groupId(id)+"/health-form"+(clientId?.let{"?clientId="+groupId(it)}?:""),token)
    fun saveHealthForm(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/health-form",token,body)
    fun diaryBalance(token:String,id:String,clientId:String)=call("/groups/"+groupId(id)+"/payments?balanceOnly=true&clientId="+groupId(clientId),token)
    fun payments(token:String,id:String,clientId:String?=null)=call("/groups/"+groupId(id)+"/payments"+(clientId?.let{"?clientId="+groupId(it)}?:""),token)
    fun olderOperations(token:String,id:String,clientId:String?,kind:String,before:String):JSONObject {
        val query=android.net.Uri.Builder().appendQueryParameter("history",kind).appendQueryParameter("before",before)
        if(clientId!=null)query.appendQueryParameter("clientId",groupId(clientId))
        return call("/groups/"+groupId(id)+"/payments?"+query.build().encodedQuery,token)
    }
    fun recordPayment(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/payments",token,body)
    fun saveTariff(token:String,id:String,body:JSONObject):JSONObject=call("/groups/"+groupId(id)+"/tariff",token,body).getJSONObject("tariff")
    fun saveWorkSettings(token:String,id:String,body:JSONObject):JSONObject=call("/groups/"+groupId(id)+"/work-settings",token,body).getJSONObject("settings")
    fun requests(token:String,id:String,week:java.time.LocalDate?,cache:Boolean=true)=call("/groups/"+groupId(id)+"/requests"+(week?.let{"?week="+it.toString()}?:""),token).also{if(cache)NativeOfflineCache.put(token,id,"requests",it)}
    fun requestHistory(token:String,id:String,week:java.time.LocalDate,clientId:String?,before:Int?=null)=
        call("/groups/"+groupId(id)+"/requests/history?week=$week"+(clientId?.let{"&clientId="+groupId(it)}?:"")+
            (before?.let{"&before=$it"}?:""),token)
    fun changeCollection(token:String,id:String,week:String,open:Boolean){
        check(call("/groups/"+groupId(id)+"/requests/"+(if(open)"open" else "close"),token,JSONObject().put("week",week)).getBoolean("ok"))
    }
    fun excludeRequest(token:String,id:String,week:String,client:String,excluded:Boolean)=call("/groups/"+groupId(id)+"/requests/exclude",token,
        JSONObject().put("week",week).put("clientId",client).put("excluded",excluded))
    fun remindRequests(token:String,id:String,week:String,client:String,previous:String)=call("/groups/"+groupId(id)+"/requests/remind",token,JSONObject().put("week",week).put("clientId",client).apply{if(previous.isNotBlank())put("previousReminderId",previous)}).getInt("queued")
    fun submitRequest(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/requests/submit",token,body).getJSONObject("response")
    fun setTrainingType(token:String,id:String,clientId:String,kind:String){
        require(kind=="regular"||kind=="personal")
        check(call("/groups/"+groupId(id)+"/members/"+groupId(clientId)+"/training-type",token,JSONObject().put("trainingType",kind)).getBoolean("ok"))
    }
    fun savedWeeks(token:String,id:String,kind:String,before:java.time.LocalDate?=null):JSONObject {
        require(kind=="calendar"||kind=="requests")
        return call("/groups/"+groupId(id)+"/weeks?kind=$kind"+(before?.let{"&before=$it"}?:""),token)
    }
    fun publicationHistory(token:String,id:String,week:java.time.LocalDate,before:Int?=null,revision:Int?=null)=
        call("/groups/"+groupId(id)+"/schedule/history?week=$week"+(before?.let{"&before=$it"}?:"")+
            (revision?.let{"&revision=$it"}?:""),token)
    fun reviewDay(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/review",token,body)
    fun publishSchedule(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/publish",token,body)
    fun withdrawSchedule(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/withdraw",token,body)
    fun amendSchedule(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/amend",token,body)
    fun markAttendance(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/attendance",token,body)
    fun editSchedule(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/edit",token,body).getJSONObject("draft")
    fun generateSchedule(token:String,id:String,body:JSONObject)=call("/groups/"+groupId(id)+"/schedule/generate",token,body).getJSONObject("draft")
    fun chat(token:String,id:String,before:Long=0)=call("/groups/"+groupId(id)+"/chat"+(if(before>0)"?before="+before else ""),token)
    fun waitChat(token:String,id:String,revision:Long)=call("/groups/"+groupId(id)+"/chat/wait?revision="+revision,token)
    fun sendChat(token:String,id:String,text:String,clientId:String,replyToId:Long?=null)=call("/groups/"+groupId(id)+"/chat/send",token,JSONObject().put("text",text).put("clientId",clientId).apply{if(replyToId!=null)put("replyToId",replyToId)})
    fun reactChat(token:String,id:String,messageId:Long,reaction:String?)=call("/groups/"+groupId(id)+"/chat/reaction",token,JSONObject().put("id",messageId).put("reaction",reaction?:JSONObject.NULL))
    fun pinChat(token:String,id:String,messageId:Long?,expectedId:Long?)=call("/groups/"+groupId(id)+"/chat/pin",token,JSONObject().put("id",messageId?:JSONObject.NULL).put("expectedId",expectedId?:JSONObject.NULL))
    fun sendChatPhoto(token:String,id:String,clientId:String,jpeg:String,text:String,target:Long?)=
        call("/groups/"+groupId(id)+"/chat/photo",token,JSONObject().put("clientId",clientId).put("jpeg",jpeg)
            .put("text",text).put("replyToId",target))
    fun chatPhoto(token:String,id:String,messageId:Long)=call("/groups/"+groupId(id)+"/chat/photo?id="+messageId,token)
    fun chatPreview(token:String,job:Long)=call("/notifications/chat-preview",token,JSONObject().put("job",job))
    fun deliveredChat(token:String,id:String,last:Long,ids:List<Long>)=call("/groups/"+groupId(id)+"/chat/read",token,
        JSONObject().put("id",last).put("ids",org.json.JSONArray(ids)).put("deliveredOnly",true))
    fun readChat(token:String,id:String,messageId:Long)=call("/groups/"+groupId(id)+"/chat/read",token,JSONObject().put("id",messageId))
    fun removeChat(token:String,id:String,messageId:Long)=call("/groups/"+groupId(id)+"/chat/remove",token,JSONObject().put("id",messageId))
    fun notifications(token:String,before:Long=0,summary:Boolean=false)=call("/notifications?excludeChat=true"+(if(summary)"&summary=true" else if(before>0)"&before="+before else ""),token)
    fun readNotifications(token:String,id:Long,clear:Boolean=false)=call(if(clear)"/notifications/clear" else "/notifications/read",token,JSONObject().put("id",id).put("excludeChat",true))
    fun androidPushState(token:String)=call("/notifications/android-push",token)
    fun registerAndroidPush(token:String,registration:String)=call("/notifications/android-push",token,JSONObject().put("enabled",true).put("registrationToken",registration))
    fun disableAndroidPush(token:String)=call("/notifications/android-push",token,JSONObject().put("enabled",false))
    fun testAndroidPush(token:String)=call("/notifications/android-push/test",token,JSONObject())
    fun notificationPreferences(token:String)=call("/notifications/preferences",token)
    fun saveNotificationPreferences(token:String,chat:Boolean,schedule:Boolean)=call("/notifications/preferences",token,JSONObject().put("chat",chat).put("schedule",schedule))
    fun me(token:String)=parseAccount(call("/me",token)).also{NativeOfflineCache.verified(token,it)}
    fun logout(token:String){check(call("/logout",token,JSONObject()).getBoolean("ok"))}
    fun group(token:String,id:String)=call("/groups/"+groupId(id),token)
    fun setException(token:String,id:String,body:JSONObject){
        check(call("/groups/"+groupId(id)+"/calendar/exception",token,body).getBoolean("ok"))
    }
    fun month(token:String,id:String,month:String)=call("/groups/"+groupId(id)+"/calendar/month?month="+month+"&journal=true",token)
    fun calendar(token:String,id:String,week:java.time.LocalDate?)=
        call("/groups/"+groupId(id)+"/calendar?attendance=true"+(week?.let{"&week="+it.toString()}?:""),token).also{NativeOfflineCache.put(token,id,"calendar",it)}
}


