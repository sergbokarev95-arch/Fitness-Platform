package ru.trenday.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val chatReactions=linkedMapOf("like" to "👍","heart" to "❤️","fire" to "🔥","laugh" to "😂","clap" to "👏")

/** Messages and unsent text live only in this active composition, not in saved state or the offline store. */
@Composable
internal fun NativeChatPanel(token:String,group:NativeGroup,foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit,
    onUnread:(Int,Boolean)->Unit={_,_->}){
    val scheme=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    var page by remember(group.id,token){mutableStateOf<JSONObject?>(null)}
    var before by remember(group.id,token){mutableLongStateOf(0L)}
    var text by remember(group.id,token){mutableStateOf("")}
    var nonce by remember(group.id,token){mutableStateOf<String?>(null)}
    var nonceText by remember(group.id,token){mutableStateOf("")}
    var replyId by remember(group.id,token){mutableStateOf<Long?>(null)}
    var fetching by remember{mutableStateOf(false)}
    var sending by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var removeId by remember{mutableStateOf<Long?>(null)}
    var pinConfirm by remember(group.id,token){mutableStateOf<Pair<Long?,Long?>?>(null)}
    val context=LocalContext.current
    var photoUri by remember(group.id,token){mutableStateOf<Uri?>(null)}
    var photoPending by remember(group.id,token){mutableStateOf<Pair<String,String>?>(null)}
    var photoId by remember(group.id,token){mutableStateOf<Long?>(null)}
    var photoBitmap by remember(group.id,token){mutableStateOf<Bitmap?>(null)}
    val scroll=rememberScrollState()
    val updateUnread by rememberUpdatedState(onUnread)
    val connected by rememberUpdatedState(foreground&&!offline)
    fun closePhoto(){photoId=null;photoBitmap=null}
    fun clear(){
        photoUri=null;photoPending=null;closePhoto()
        page=null;before=0L;text="";nonce=null;nonceText="";removeId=null;replyId=null;pinConfirm=null
    }
    fun failure(e:Exception){
        val status=(e as? NativeFailure)?.status
        if(status in listOf(401,403,404)||status==null||status>=500){
            clear();updateUnread(0,true);onAuthFailure()
        }
        error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:when(status){
            401,403,404->"Доступ к чату изменился."
            429->"Слишком много запросов. Попробуй позже."
            else->"Не удалось подтвердить связь с чатом."
        }
    }
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null&&!offline){photoUri=uri;photoPending=null}
    }
    suspend fun load(target:Long){
        if(!foreground||offline||fetching)return
        fetching=true
        try{
            val data=withContext(Dispatchers.IO){NativeApi.chat(token,group.id,target)}
            if(!connected)return
            before=target;page=data;error=null
            val messages=data.getJSONArray("messages")
            if(photoId!=null&&messages.objects().none{it.optLong("id")==photoId&&it.optBoolean("hasPhoto")&&!it.optBoolean("removed")}&&data.optJSONObject("pinned")?.let{it.optLong("id")==photoId&&it.optBoolean("hasPhoto")}!=true)closePhoto()
            if(target!=0L||messages.objects().none{it.optLong("id")==replyId&&!it.optBoolean("removed")})replyId=null
            if(target==0L&&data.optInt("unread")>0&&messages.length()>0){
                val last=messages.getJSONObject(messages.length()-1).getLong("id")
                val read=withContext(Dispatchers.IO){NativeApi.readChat(token,group.id,last)}
                if(connected){
                    page=JSONObject(data.toString()).put("lastRead",read.getLong("lastRead")).put("unread",read.getInt("unread"))
                    updateUnread(read.getInt("unread"),true)
                }
            }else if(connected)updateUnread(data.optInt("unread"),false)
        }catch(e:CancellationException){throw e}
        catch(e:Exception){failure(e)}
        finally{fetching=false}
    }
    LaunchedEffect(group.id,token,foreground,offline){
        if(offline||!foreground){clear();return@LaunchedEffect}
        while(true){
            if(sending||fetching){delay(250);continue}
            val snapshot=page
            val revision=snapshot?.optLong("revision",-1L)?:-1L
            if(revision<0L){load(before);delay(800);continue}
            try{
                withContext(Dispatchers.IO){NativeApi.waitChat(token,group.id,revision)}
                if(connected&&!sending&&!fetching&&page?.optLong("revision",-1L)==revision)load(before)
                delay(250)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(connected&&!sending&&!fetching)load(before)
                delay(5000)
            }
        }
    }
    val messages=page?.optJSONArray("messages")?.objects().orEmpty()
    val last=messages.lastOrNull()?.optLong("id")
    LaunchedEffect(before,last){if(before==0L)scroll.scrollTo(scroll.maxValue) else scroll.scrollTo(0)}
    fun send(){
        if(offline||!foreground||sending||fetching||before!=0L||page==null)return
        val body=text.trim()
        if(body.isBlank()||body.length>1000)return
        val target=replyId
        val signature=JSONObject().put("text",body).put("replyToId",target?:JSONObject.NULL).toString()
        if(nonce==null||nonceText!=signature){nonce=UUID.randomUUID().toString();nonceText=signature}
        val key=nonce?:return
        sending=true;error=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.sendChat(token,group.id,body,key,target)}
                text="";nonce=null;nonceText="";replyId=null
                load(0L)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{sending=false}
        }
    }
    fun sendPhoto(){
        val uri=photoUri?:return
        if(!connected||sending||fetching||before!=0L||page==null)return
        sending=true;error=null
        scope.launch{
            try{
                val pending=photoPending?:withContext(Dispatchers.IO){Pair(UUID.randomUUID().toString(),NativeChatPhotos.prepare(context.contentResolver,uri))}
                if(!connected)return@launch
                photoPending=pending
                withContext(Dispatchers.IO){NativeApi.sendChatPhoto(token,group.id,pending.first,pending.second)}
                photoUri=null;photoPending=null;load(0L)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(e is NativeFailure)failure(e) else error="Не удалось обработать или отправить фотографию."}
            finally{sending=false}
        }
    }
    fun viewPhoto(id:Long){
        if(!connected||sending||fetching)return
        sending=true;error=null;closePhoto()
        scope.launch{
            try{
                val bitmap=withContext(Dispatchers.IO){NativeChatPhotos.decode(NativeApi.chatPhoto(token,group.id,id).getString("jpeg"))}
                if(connected){photoId=id;photoBitmap=bitmap}else bitmap.recycle()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(e is NativeFailure&&e.status!=404)failure(e) else error="Фотография недоступна."}
            finally{sending=false}
        }
    }
    fun react(id:Long,kind:String?){
        if(!connected||sending||fetching||page==null)return
        sending=true;error=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.reactChat(token,group.id,id,kind)}
                load(before)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{sending=false}
        }
    }
    fun pin(target:Long?,expected:Long?){
        if(!connected||sending||fetching||page?.optBoolean("canModerate")!=true)return
        sending=true;error=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.pinChat(token,group.id,target,expected)}
                pinConfirm=null;load(before)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){pinConfirm=null;failure(e);if((e as? NativeFailure)?.status==409)load(before)}
            finally{sending=false}
        }
    }
    fun remove(id:Long){
        if(offline||!foreground||sending||fetching||page?.optBoolean("canModerate")!=true)return
        sending=true;error=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.removeChat(token,group.id,id)}
                removeId=null;load(before)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{sending=false}
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(group.name,modifier=Modifier.weight(1f),fontSize=13.sp,color=scheme.onSurfaceVariant)
            TrenTextButton(onClick={scope.launch{load(before)}},enabled=!offline&&foreground&&!fetching&&!sending){Text("Обновить")}
        }
        if(offline||!foreground){
            Text("Чат доступен после восстановления соединения.",fontSize=14.sp,color=scheme.onSurfaceVariant)
        }else{
            page?.optJSONObject("pinned")?.let{pinned->
                Surface(shape=RoundedCornerShape(TrenDesignTokens.slotRadius.dp),border=BorderStroke(1.dp,scheme.primary),modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                        Text("Закреплённое сообщение",fontWeight=FontWeight.Bold,color=scheme.primary,fontSize=13.sp)
                        Text(pinned.optString("author"),fontSize=12.sp,color=scheme.onSurfaceVariant)
                        Column(Modifier.heightIn(max=140.dp).verticalScroll(rememberScrollState())){Text(pinned.optString("text"),fontSize=14.sp)}
                        if(pinned.optBoolean("hasPhoto"))TrenTextButton(enabled=!sending&&!fetching,onClick={viewPhoto(pinned.getLong("id"))}){Text("Открыть фото")}
                        if(page?.optBoolean("canModerate")==true)TrenTextButton(enabled=!sending&&!fetching,onClick={pinConfirm=Pair(null,pinned.getLong("id"))}){Text("Открепить")}
                    }
                }
            }
            if(page?.optBoolean("hasOlder")==true||before!=0L)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(page?.optBoolean("hasOlder")==true&&messages.isNotEmpty())
                    DraftOption("Ранее",false,fetching||sending){scope.launch{load(messages.first().getLong("id"))}}
                if(before!=0L)DraftOption("Последние",false,fetching||sending){scope.launch{load(0L)}}
            }
            Column(Modifier.fillMaxWidth().heightIn(min=100.dp,max=350.dp).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(page==null)Text(if(fetching)"Загрузка…" else "Чат пока недоступен.",color=scheme.onSurfaceVariant,fontSize=14.sp)
                else if(messages.isEmpty())Text("Пока нет сообщений.",color=scheme.onSurfaceVariant,fontSize=14.sp)
                for(m in messages){
                    val mine=m.optBoolean("mine")
                    Surface(color=scheme.surface,shape=RoundedCornerShape(TrenDesignTokens.slotRadius.dp),
                        border=BorderStroke(1.dp,if(mine)scheme.primary else scheme.outline),
                        modifier=Modifier.fillMaxWidth(.90f).align(if(mine)Alignment.End else Alignment.Start)){
                        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(m.getString("author")+(if(m.optString("role")=="trainer")" · Тренер" else ""),fontSize=12.sp,color=scheme.primary,fontWeight=FontWeight.SemiBold)
                            if(!m.optBoolean("removed"))m.optJSONObject("replyTo")?.let{q->
                                Text(if(q.optBoolean("available"))"Ответ: "+q.optString("author")+" · "+q.optString("text") else "Исходное сообщение недоступно",fontSize=12.sp,color=scheme.onSurfaceVariant)
                            }
                            Text(if(m.optBoolean("removed"))"Сообщение удалено" else m.optString("text"),fontSize=14.sp,
                                color=if(m.optBoolean("removed"))scheme.onSurfaceVariant else scheme.onSurface)
                            if(!m.optBoolean("removed")&&m.optBoolean("hasPhoto"))TrenTextButton(enabled=!sending&&!fetching,onClick={viewPhoto(m.getLong("id"))}){Text("Открыть фото")}
                            if(!m.optBoolean("removed")){
                                val reactions=m.optJSONArray("reactions")?.objects().orEmpty()
                                val mineReaction=reactions.firstOrNull{it.optBoolean("mine")}?.optString("kind")
                                var expanded by remember(m.getLong("id")){mutableStateOf(false)}
                                if(reactions.isNotEmpty())reactions.chunked(3).forEach{items->
                                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                        items.forEach{r->
                                            val kind=r.optString("kind")
                                            FilterChip(selected=r.optBoolean("mine"),enabled=!sending&&!fetching,
                                                onClick={react(m.getLong("id"),if(r.optBoolean("mine"))null else kind)},
                                                label={Text((chatReactions[kind]?:"")+" "+r.optInt("count"),fontSize=12.sp)})
                                        }
                                    }
                                }
                                Box{
                                    TrenTextButton(enabled=!sending&&!fetching,onClick={expanded=true}){Text(if(mineReaction==null)"Реакция" else "Изменить реакцию",fontSize=12.sp)}
                                    DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                                        chatReactions.forEach{(kind,emoji)->DropdownMenuItem(text={Text(emoji)},onClick={expanded=false;react(m.getLong("id"),kind)})}
                                        if(mineReaction!=null)DropdownMenuItem(text={Text("Убрать реакцию")},onClick={expanded=false;react(m.getLong("id"),null)})
                                    }
                                }
                            }
                            Row(verticalAlignment=Alignment.CenterVertically){
                                val time=runCatching{OffsetDateTime.parse(m.getString("createdAt")).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))}.getOrDefault("")
                                Text(time,fontSize=11.sp,color=scheme.onSurfaceVariant,modifier=Modifier.weight(1f))
                                if(before==0L&&!m.optBoolean("removed"))
                                    TrenTextButton(enabled=!sending&&!fetching,onClick={replyId=m.getLong("id")},contentPadding=PaddingValues(horizontal=4.dp)){Text("Ответить",fontSize=12.sp)}
                                if(page?.optBoolean("canModerate")==true&&!m.optBoolean("removed"))
                                    TrenTextButton(enabled=!sending&&!fetching,onClick={removeId=m.getLong("id")},contentPadding=PaddingValues(horizontal=4.dp)){Text("Удалить",fontSize=12.sp,color=scheme.error)}
                            }
                            if(page?.optBoolean("canModerate")==true&&!m.optBoolean("removed")&&page?.optJSONObject("pinned")?.optLong("id")!=m.getLong("id"))
                                TrenTextButton(enabled=!sending&&!fetching,onClick={pinConfirm=Pair(m.getLong("id"),page?.optJSONObject("pinned")?.getLong("id"))}){Text("Закрепить",fontSize=12.sp)}
                        }
                    }
                }
            }
            val unread=page?.optInt("unread")?:0
            if(unread>0)Text("Непрочитанных: "+unread,fontSize=12.sp,color=scheme.onSurfaceVariant)
            if(before==0L&&page!=null){
                TrenTextButton(enabled=!sending&&!fetching,onClick={photoPicker.launch("image/*")}){Text(if(photoUri==null)"Выбрать фото" else "Заменить фото")}
                if(photoUri!=null){
                    Text("Фото выбрано",fontSize=12.sp)
                    ShellButton("Отправить фото",::sendPhoto,enabled=!sending&&!fetching)
                    TrenTextButton(enabled=!sending,onClick={photoUri=null;photoPending=null}){Text("Отмена")}
                }
                messages.firstOrNull{it.optLong("id")==replyId&&!it.optBoolean("removed")}?.let{q->
                    Text("Ответ: "+q.optString("author")+" · "+q.optString("text").take(160),fontSize=12.sp,color=scheme.onSurfaceVariant)
                    TrenTextButton(onClick={replyId=null},enabled=!sending){Text("Отменить ответ")}
                }
                OutlinedTextField(value=text,onValueChange={if(it.length<=1000)text=it},label={Text("Сообщение")},minLines=2,maxLines=4,
                    enabled=!sending,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp))
                ShellButton(if(sending)"Отправка…" else "Отправить",::send,enabled=text.isNotBlank()&&!fetching&&!sending,primary=true)
            }
        }
        error?.let{Text(it,color=scheme.error,fontSize=13.sp)}
    }
    photoBitmap?.takeUnless{offline||!foreground}?.let{bitmap->
        TrenPopupDialog(onDismissRequest=::closePhoto,title={Text("Фотография")},
            text={Image(bitmap.asImageBitmap(),"Фото из группового чата",modifier=Modifier.fillMaxWidth().heightIn(max=400.dp))},
            confirmButton={TrenTextButton(onClick=::closePhoto){Text("Готово")}})
    }
    pinConfirm?.takeUnless{offline||!foreground}?.let{(target,expected)->
        TrenPopupDialog(onDismissRequest={if(!sending)pinConfirm=null},
            title={Text(if(target==null)"Открепить сообщение?" else if(expected!=null)"Заменить закрепление?" else "Закрепить сообщение?")},
            text={Text("Изменение увидят все участники этой группы.")},
            confirmButton={TrenTextButton(enabled=!sending&&!fetching,onClick={pin(target,expected)}){Text("Подтвердить")}},
            dismissButton={TrenTextButton(enabled=!sending,onClick={pinConfirm=null}){Text("Отмена")}})
    }
    removeId?.takeUnless{offline||!foreground}?.let{id->
        TrenPopupDialog(onDismissRequest={if(!sending)removeId=null},title={Text("Удалить сообщение?")},
            text={Text("В чате останется отметка об удалении без текста сообщения.")},
            confirmButton={TrenTextButton(enabled=!sending&&!fetching,onClick={remove(id)}){Text("Удалить",color=scheme.error)}},
            dismissButton={TrenTextButton(enabled=!sending,onClick={removeId=null}){Text("Отмена")}})
    }
}
