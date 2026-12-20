package ru.trenday.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.appleuikit.glass.GlassCard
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val chatReactions=linkedMapOf("like" to "👍","heart" to "❤️","fire" to "🔥","laugh" to "😂","clap" to "👏")

/** Messages and unsent text live only in this active composition, not in saved state or the offline store. */
@Composable
internal fun NativeChatPanel(token:String,group:NativeGroup,foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit,modifier:Modifier=Modifier,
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
    var followEnd by remember{mutableStateOf(true)}
    LaunchedEffect(scroll){
        snapshotFlow{scroll.value to scroll.maxValue}.collect{(value,max)->
            if(scroll.isScrollInProgress)followEnd=max-value<48
            else if(followEnd&&before==0L&&max!=Int.MAX_VALUE&&value<max)scroll.scrollTo(max)
        }
    }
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
    var picking by remember(group.id,token){mutableStateOf(false)}
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        picking=false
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
            if(messages.objects().none{it.optLong("id")==replyId&&!it.optBoolean("removed")})replyId=null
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
        if(offline||!foreground){
            if(!offline&&picking){page=null;closePhoto();removeId=null;pinConfirm=null}
            else clear()
            return@LaunchedEffect
        }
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
    LaunchedEffect(before,last){if(before==0L){if(followEnd)scroll.scrollTo(scroll.maxValue)}else scroll.scrollTo(0)}
    fun send(){
        if(offline||!foreground||sending||fetching||page==null)return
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
                text="";nonce=null;nonceText="";replyId=null;followEnd=true
                load(0L)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{sending=false}
        }
    }
    fun sendPhoto(){
        val uri=photoUri?:return
        if(!connected||sending||fetching||page==null)return
        sending=true;error=null
        scope.launch{
            try{
                val pending=photoPending?:withContext(Dispatchers.IO){Pair(UUID.randomUUID().toString(),NativeChatPhotos.prepare(context.contentResolver,uri))}
                if(!connected)return@launch
                photoPending=pending
                withContext(Dispatchers.IO){NativeApi.sendChatPhoto(token,group.id,pending.first,pending.second)}
                photoUri=null;photoPending=null;followEnd=true;load(0L)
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
    val focus=remember{FocusRequester()}
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(group.name,modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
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
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(page==null)Text(if(fetching)"Загрузка…" else "Чат пока недоступен.",color=scheme.onSurfaceVariant,fontSize=14.sp)
                else if(messages.isEmpty())Text("Пока нет сообщений.",color=scheme.onSurfaceVariant,fontSize=14.sp)
                for(m in messages)key(m.getLong("id")){
                    val id=m.getLong("id")
                    MessageBubble(m,page?.optBoolean("canModerate")==true,page?.optJSONObject("pinned")?.optLong("id"),
                        !sending&&!fetching,
                        onReply={replyId=id;focus.requestFocus()},
                        onReact={react(id,it)},onPin={pinConfirm=it},onRemove={removeId=id},onPhoto={viewPhoto(id)})
                }
            }
            if(page!=null){
                GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(4.dp),spacing=3.dp,shape=RoundedCornerShape(26.dp)){
                    messages.firstOrNull{it.optLong("id")==replyId&&!it.optBoolean("removed")}?.let{q->
                        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(start=10.dp)){
                            Box(Modifier.weight(1f)){ChatQuote(q)}
                            TextButton(onClick={replyId=null},enabled=!sending){Text("×",fontSize=23.sp)}
                        }
                    }
                    Row(verticalAlignment=Alignment.CenterVertically){
                        TrenIconButton(R.drawable.ic_paperclip,"Прикрепить фото",{picking=true;photoPicker.launch("image/*")},!sending&&!fetching)
                        Box(Modifier.weight(1f).padding(horizontal=8.dp,vertical=6.dp)){
                            if(text.isEmpty())Text("Сообщение",color=scheme.onSurfaceVariant,fontSize=16.sp)
                            BasicTextField(value=text,onValueChange={if(it.length<=1000)text=it},maxLines=4,
                                enabled=!sending,modifier=Modifier.fillMaxWidth().focusRequester(focus),
                                cursorBrush=SolidColor(scheme.primary),textStyle=LocalTextStyle.current.copy(color=scheme.onSurface,fontSize=16.sp))
                        }
                        ChatSend(!sending&&!fetching&&text.isNotBlank(),::send)
                    }
                }
                if(photoUri!=null)DiaryDialog(onDismissRequest={if(!sending){photoUri=null;photoPending=null}},
                    title={Text("Отправить фото?")},text={Text("Фотография будет отправлена в группу «"+group.name+"» отдельным сообщением.")},
                    confirmButton={Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center){ChatSend(!sending&&!fetching,::sendPhoto)}},
                    dismissButton={ShellButton("Отмена",{photoUri=null;photoPending=null},enabled=!sending)})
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

@Composable
private fun ChatSend(enabled:Boolean,send:()->Unit){
    TrenGlassAction(onClick=send,modifier=Modifier.size(44.dp),primary=true,enabled=enabled,
        contentPadding=PaddingValues(0.dp),minHeight=44.dp){
        Icon(painterResource(R.drawable.ic_send),"Отправить",modifier=Modifier.size(24.dp))
    }
}

@Composable
private fun ChatQuote(q:JSONObject){
    val scheme=MaterialTheme.colorScheme
    val available=q.optBoolean("available",true)
    Row(Modifier.background(scheme.primary.copy(alpha=.08f),RoundedCornerShape(8.dp))
        .height(IntrinsicSize.Min)){
        Box(Modifier.fillMaxHeight().width(3.dp).background(scheme.primary))
        Column(Modifier.padding(horizontal=8.dp,vertical=4.dp)){
            if(available)Text(q.optString("author"),fontSize=13.sp,fontWeight=FontWeight.SemiBold,
                color=scheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(if(available)q.optString("text").ifBlank{"Фото"} else "Сообщение недоступно",
                fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=scheme.onSurface)
        }
    }
}

@Composable
private fun MessageBubble(m:JSONObject,moderator:Boolean,pinned:Long?,enabled:Boolean,
    onReply:()->Unit,onReact:(String?)->Unit,onPin:(Pair<Long?,Long?>)->Unit,onRemove:()->Unit,onPhoto:()->Unit){
    val scheme=MaterialTheme.colorScheme
    val id=m.getLong("id")
    val mine=m.optBoolean("mine")
    val removed=m.optBoolean("removed")
    val reactions=m.optJSONArray("reactions")?.objects().orEmpty()
    val chosen=reactions.firstOrNull{it.optBoolean("mine")}?.optString("kind")
    var menu by remember{mutableStateOf(false)}
    var shift by remember{mutableFloatStateOf(0f)}
    val threshold=with(LocalDensity.current){52.dp.toPx()}
    val currentReply by rememberUpdatedState(onReply)
    val canAct by rememberUpdatedState(enabled&&!removed)
    val shape=RoundedCornerShape(18.dp,18.dp,if(mine)4.dp else 18.dp,if(mine)18.dp else 4.dp)
    val gestures=if(removed)Modifier else Modifier.pointerInput(id){
        detectTapGestures(onLongPress={if(canAct)menu=true})
    }.pointerInput(id){
        detectHorizontalDragGestures(onDragEnd={
            if(shift>=threshold&&canAct)currentReply()
            shift=0f
        },onDragCancel={shift=0f}){change,dx->
            if(canAct){change.consume();shift=(shift+dx).coerceIn(0f,threshold*1.35f)}
        }
    }
    val time=remember(m.optString("createdAt")){
        runCatching{OffsetDateTime.parse(m.getString("createdAt")).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM  HH:mm"))}.getOrDefault("")
    }
    Box(Modifier.fillMaxWidth(),contentAlignment=if(mine)Alignment.CenterEnd else Alignment.CenterStart){
        Box(Modifier.fillMaxWidth(.88f).wrapContentWidth(if(mine)Alignment.End else Alignment.Start)){
            if(shift>0f)Text("↩",Modifier.align(Alignment.CenterStart).padding(start=6.dp),fontSize=22.sp,
                color=scheme.primary.copy(alpha=(shift/threshold).coerceAtMost(1f)))
            Column(Modifier.offset{androidx.compose.ui.unit.IntOffset(shift.toInt(),0)}.then(gestures)
                .background(if(mine)scheme.primary.copy(alpha=.11f).compositeOver(scheme.surface) else scheme.surface,shape)
                .padding(horizontal=12.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(m.optString("author"),fontSize=13.sp,lineHeight=16.sp,color=scheme.primary,fontWeight=FontWeight.SemiBold)
                if(!removed)m.optJSONObject("replyTo")?.let{ChatQuote(it)}
                if(!removed&&m.optBoolean("hasPhoto")){
                    Text("Открыть фото",Modifier.clickable(enabled=enabled,onClick=onPhoto).padding(vertical=6.dp),color=scheme.primary)
                }else Text(if(removed)"Сообщение удалено" else m.optString("text"),fontSize=16.sp,lineHeight=20.sp,
                    color=if(removed)scheme.onSurfaceVariant else scheme.onSurface)
                if(!removed)for(batch in reactions.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    for(r in batch){
                        val kind=r.optString("kind")
                        Text(chatReactions[kind].orEmpty()+" "+r.optInt("count"),fontSize=13.sp,
                            modifier=Modifier.background(scheme.primary.copy(alpha=if(chosen==kind).19f else .07f),RoundedCornerShape(16.dp))
                                .clickable(enabled=enabled){onReact(if(chosen==kind)null else kind)}.padding(horizontal=8.dp,vertical=4.dp))
                    }
                }
                Text(time,Modifier.align(Alignment.End),fontSize=11.sp,lineHeight=13.sp,color=scheme.onSurfaceVariant)
            }
            if(menu&&!removed)Popup(alignment=if(mine)Alignment.BottomEnd else Alignment.BottomStart,
                onDismissRequest={menu=false},properties=PopupProperties(focusable=true)){
                Surface(shape=RoundedCornerShape(22.dp),color=scheme.surface,border=BorderStroke(1.dp,scheme.outline.copy(alpha=.2f))){
                    Column(Modifier.width(242.dp).padding(6.dp)){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                            for((kind,emoji) in chatReactions)Box(Modifier.size(44.dp)
                                .background(scheme.primary.copy(alpha=if(kind==chosen).15f else 0f),RoundedCornerShape(22.dp))
                                .clickable(enabled=enabled){menu=false;onReact(if(kind==chosen)null else kind)},contentAlignment=Alignment.Center){
                                Text(emoji,fontSize=23.sp)
                            }
                        }
                        @Composable fun action(label:String,danger:Boolean=false,go:()->Unit){
                            HorizontalDivider(color=scheme.outline.copy(alpha=.2f),thickness=.5.dp)
                            Text(label,Modifier.fillMaxWidth().clickable(enabled=enabled){menu=false;go()}.padding(13.dp),
                                color=if(danger)scheme.error else scheme.onSurface,fontSize=16.sp)
                        }
                        action("Ответить"){onReply()}
                        if(moderator){
                            action(if(pinned==id)"Открепить" else "Закрепить"){onPin(Pair(if(pinned==id)null else id,pinned))}
                            action("Удалить",true){onRemove()}
                        }
                    }
                }
            }
        }
    }
}
