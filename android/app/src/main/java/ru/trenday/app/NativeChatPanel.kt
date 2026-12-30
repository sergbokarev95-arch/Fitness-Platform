package ru.trenday.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import dev.appleuikit.glass.frostedHeader
import dev.appleuikit.glass.glassSurface
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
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
internal fun NativeChatPanel(token:String,group:NativeGroup,foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit,modifier:Modifier,bottom:Dp,scroll:LazyListState,top:Dp=0.dp,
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
    var outgoing by remember{mutableStateOf<String?>(null)}
    var sending by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var removeId by remember{mutableStateOf<Long?>(null)}
    var pinConfirm by remember(group.id,token){mutableStateOf<Pair<Long?,Long?>?>(null)}
    val context=LocalContext.current
    var photoUri by remember(group.id,token){mutableStateOf<Uri?>(null)}
    var photoPending by remember(group.id,token){mutableStateOf<Pair<String,String>?>(null)}
    var photoId by remember(group.id,token){mutableStateOf<Long?>(null)}
    var photoBitmap by remember(group.id,token){mutableStateOf<Pair<Bitmap,String>?>(null)}
    val transcript=rememberLayerBackdrop()
    val density=LocalDensity.current
    var barHeight by remember{mutableStateOf(52.dp)}
    var preview by remember{mutableStateOf<Bitmap?>(null)}
    val thumbnails=remember{android.util.LruCache<Long,Bitmap>(10)}
    LaunchedEffect(photoUri,foreground,offline){
        val uri=photoUri
        preview=null
        if(uri!=null&&foreground&&!offline){
            try{
                val prepared=withContext(Dispatchers.IO){
                    val data=NativeChatPhotos.prepare(context.contentResolver,uri)
                    data to NativeChatPhotos.decode(data,true)
                }
                photoPending=UUID.randomUUID().toString() to prepared.first
                preview=prepared.second
            }catch(e:CancellationException){throw e}
            catch(e:Exception){photoUri=null;photoPending=null;error="Не удалось прикрепить фото. Выбери другое изображение до 15 МБ."}
        }
    }
    val updateUnread by rememberUpdatedState(onUnread)
    val connected by rememberUpdatedState(foreground&&!offline)
    fun closePhoto(){photoId=null;photoBitmap=null}
    fun clear(){
        photoUri=null;photoPending=null;preview=null;thumbnails.evictAll();closePhoto()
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
            messages.objects().filter{it.optBoolean("removed")}.forEach{thumbnails.remove(it.optLong("id"))}
            if(messages.objects().none{it.optLong("id")==replyId&&!it.optBoolean("removed")})replyId=null
            updateUnread(data.optInt("unread"),false)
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
    LaunchedEffect(before){scroll.scrollToItem(0)}
    var previousLast by remember{mutableStateOf<Long?>(null)}
    val atEnd by remember(scroll){derivedStateOf{scroll.firstVisibleItemIndex==0&&scroll.firstVisibleItemScrollOffset<48}}
    LaunchedEffect(page,atEnd,foreground,offline,before){
        val data=page?:return@LaunchedEffect
        if(!connected||data.optInt("unread")==0||messages.isEmpty())return@LaunchedEffect
        val newest=messages.last().getLong("id")
        try{
            if(before==0L&&atEnd){
                delay(180)
                if(!connected||!atEnd||page!==data)return@LaunchedEffect
                val read=withContext(Dispatchers.IO){NativeApi.readChat(token,group.id,newest)}
                if(connected&&page===data){
                    page=JSONObject(data.toString()).put("lastRead",read.getLong("lastRead")).put("unread",read.getInt("unread"))
                    updateUnread(read.getInt("unread"),true)
                }
            }else{
                val ids=messages.filter{!it.optBoolean("mine")&&!it.optBoolean("removed")}.map{it.getLong("id")}
                if(ids.isNotEmpty())withContext(Dispatchers.IO){NativeApi.deliveredChat(token,group.id,newest,ids)}
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){if((e as? NativeFailure)?.status in listOf(401,403,404))failure(e)}
    }
    val last=messages.lastOrNull()?.optLong("id")
    LaunchedEffect(last){
        if(before==0L&&last!=previousLast&&scroll.firstVisibleItemIndex<=1&&scroll.firstVisibleItemScrollOffset<48&&!scroll.isScrollInProgress)
            scroll.scrollToItem(0)
        previousLast=last
    }
    fun send(){
        if(offline||!foreground||sending||fetching||page==null)return
        val body=text.trim()
        val attachment=photoPending
        if((body.isBlank()&&attachment==null)||(photoUri!=null&&attachment==null)||body.length>1000)return
        val target=replyId
        val signature=JSONObject().put("attachment",attachment?.first).put("text",body).put("replyToId",target?:JSONObject.NULL).toString()
        if(nonce==null||nonceText!=signature){nonce=UUID.randomUUID().toString();nonceText=signature}
        val key=nonce?:return
        outgoing=body.ifBlank{"Фотография"}
        sending=true;error=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){
                    if(attachment==null)NativeApi.sendChat(token,group.id,body,key,target)
                    else NativeApi.sendChatPhoto(token,group.id,key,attachment.second,body,target)
                }
                text="";nonce=null;nonceText="";replyId=null;photoUri=null;photoPending=null;preview=null
                load(0L)
                scroll.scrollToItem(0)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{outgoing=null;sending=false}
        }
    }
    fun viewPhoto(id:Long){
        if(!connected||sending||fetching)return
        sending=true;error=null;closePhoto()
        scope.launch{
            try{
                val bitmap=withContext(Dispatchers.IO){NativeApi.chatPhoto(token,group.id,id).getString("jpeg").let{NativeChatPhotos.decode(it) to it}}
                if(connected){photoId=id;photoBitmap=bitmap}else bitmap.first.recycle()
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
    Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp)){
        if(offline||!foreground)Spacer(Modifier.height(top))
        if(offline||!foreground){
            Text("Чат доступен после восстановления соединения.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
        }else{
            var topPanelHeight by remember{mutableStateOf(40.dp)}
            Box(Modifier.fillMaxWidth().weight(1f)){
              LazyColumn(state=scroll,reverseLayout=true,
                modifier=Modifier.fillMaxSize().then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(transcript) else Modifier)
                    .background(LocalTrenGlassTheme.current.background),
                contentPadding=PaddingValues(bottom=bottom+barHeight+8.dp,top=top+topPanelHeight+6.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp,Alignment.Bottom)){
                outgoing?.let{line->item(key="sending"){
                    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterEnd){
                        Row(Modifier.background(scheme.surface,RoundedCornerShape(16.dp)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(line,Modifier.weight(1f,fill=false),maxLines=2,overflow=TextOverflow.Ellipsis)
                            Spacer(Modifier.width(6.dp));ChatReceipt("sending")
                        }
                    }
                }}
                if(messages.isEmpty()&&outgoing==null)item{Text(if(page!=null)"Пока нет сообщений." else if(fetching)"Загрузка…" else "Чат пока недоступен.",color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp)}
                items(messages.asReversed(),key={it.getLong("id")}){m->
                    val id=m.getLong("id")
                    MessageBubble(m,page?.optJSONObject("receipts")?.optString(id.toString()).orEmpty(),token,group.id,thumbnails,page?.optBoolean("canModerate")==true,page?.optJSONObject("pinned")?.optLong("id"),
                        !sending&&!fetching,
                        onReply={replyId=id;focus.requestFocus()},
                        onReact={react(id,it)},onPin={pinConfirm=it},onRemove={removeId=id},onPhoto={viewPhoto(id)})
                }
            }
            Column(Modifier.align(Alignment.TopCenter).padding(top=top).fillMaxWidth()
                .onSizeChanged{topPanelHeight=with(density){it.height.toDp()}}
                .frostedHeader(transcript,LocalTrenGlassTheme.current).padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            page?.optJSONObject("pinned")?.let{pinned->
                Row(Modifier.fillMaxWidth().background(scheme.surface,RoundedCornerShape(14.dp)).padding(horizontal=10.dp),
                    verticalAlignment=Alignment.CenterVertically){
                    val id=pinned.getLong("id")
                    if(pinned.optBoolean("hasPhoto"))ChatImage(token,group.id,id,thumbnails,Modifier.size(42.dp),onOpen={viewPhoto(id)})
                    Column(Modifier.weight(1f).padding(6.dp)){
                        Text("Закреплено · "+pinned.optString("author"),fontSize=TrenDesignTokens.typeCaption.sp,maxLines=1,color=scheme.primary)
                        Text(pinned.optString("text"),fontSize=TrenDesignTokens.typeCaption.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if(page?.optBoolean("canModerate")==true)TrenTextButton(enabled=!sending&&!fetching,onClick={pinConfirm=Pair(null,id)}){Text("Открепить")}
                }
            }
            if(page?.optBoolean("hasOlder")==true||before!=0L)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(page?.optBoolean("hasOlder")==true&&messages.isNotEmpty())
                    DraftOption("Ранее",false,fetching||sending){scope.launch{load(messages.first().getLong("id"))}}
                if(before!=0L)DraftOption("Последние",false,fetching||sending){scope.launch{load(0L)}}
            }
            }
            if(page!=null){
                Column(Modifier.align(Alignment.BottomCenter).padding(bottom=bottom).fillMaxWidth()
                    .onSizeChanged{barHeight=with(density){it.height.toDp()}}
                    .glassSurface(transcript,LocalTrenGlassTheme.current,RoundedCornerShape(26.dp)).padding(4.dp),
                    verticalArrangement=Arrangement.spacedBy(3.dp)){
                    if(photoUri!=null)Row(Modifier.padding(start=10.dp),verticalAlignment=Alignment.CenterVertically){
                        preview?.let{Image(it.asImageBitmap(),"Прикреплённое фото",Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)}
                            ?:Text("Подготовка фото…",fontSize=TrenDesignTokens.typeCaption.sp)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick={photoUri=null;photoPending=null;preview=null},enabled=!sending){Text("Убрать")}
                    }
                    messages.firstOrNull{it.optLong("id")==replyId&&!it.optBoolean("removed")}?.let{q->
                        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(start=10.dp)){
                            Box(Modifier.weight(1f)){ChatQuote(q)}
                            TextButton(onClick={replyId=null},enabled=!sending){Text("×",fontSize=TrenDesignTokens.typeHeading.sp)}
                        }
                    }
                    Row(verticalAlignment=Alignment.CenterVertically){
                        TrenIconButton(R.drawable.ic_paperclip,"Прикрепить фото",{picking=true;photoPicker.launch("image/*")},!sending&&!fetching)
                        Box(Modifier.weight(1f).padding(horizontal=8.dp,vertical=6.dp)){
                            if(text.isEmpty())Text("Сообщение",color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeBody.sp)
                            BasicTextField(value=text,keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Sentences),onValueChange={if(it.length<=1000)text=it},maxLines=4,
                                enabled=!sending,modifier=Modifier.fillMaxWidth().focusRequester(focus),
                                cursorBrush=SolidColor(scheme.primary),textStyle=LocalTextStyle.current.copy(color=scheme.onSurface,fontSize=TrenDesignTokens.typeBody.sp))
                        }
                        ChatSend(!sending&&!fetching&&(if(photoUri!=null)photoPending!=null else text.isNotBlank()),::send)
                    }
                }
            }
            }
        }
        error?.let{Text(it,color=scheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
    }
    photoBitmap?.takeUnless{offline||!foreground}?.let{bitmap->
        ChatPhotoViewer(bitmap.first,bitmap.second,::closePhoto)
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
            if(available)Text(q.optString("author"),fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium,
                color=scheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(if(available)q.optString("text").ifBlank{"Фото"} else "Сообщение недоступно",
                fontSize=TrenDesignTokens.typeCaption.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=scheme.onSurface)
        }
    }
}

@Composable
private fun MessageBubble(m:JSONObject,receipt:String,token:String,gid:String,cache:android.util.LruCache<Long,Bitmap>,moderator:Boolean,pinned:Long?,enabled:Boolean,
    onReply:()->Unit,onReact:(String?)->Unit,onPin:(Pair<Long?,Long?>)->Unit,onRemove:()->Unit,onPhoto:()->Unit){
    val scheme=MaterialTheme.colorScheme
    val id=m.getLong("id")
    val mine=m.optBoolean("mine")
    val removed=m.optBoolean("removed")
    val reactions=m.optJSONArray("reactions")?.objects().orEmpty()
    val chosen=reactions.firstOrNull{it.optBoolean("mine")}?.optString("kind")
    val view=LocalView.current
    var menu by remember(id){mutableStateOf(false)}
    fun showMenu(){
        if(!menu){
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            menu=true
        }
    }
    var shift by remember{mutableFloatStateOf(0f)}
    val threshold=with(LocalDensity.current){52.dp.toPx()}
    val currentReply by rememberUpdatedState(onReply)
    val canAct by rememberUpdatedState(enabled&&!removed)
    val shape=RoundedCornerShape(18.dp,18.dp,if(mine)4.dp else 18.dp,if(mine)18.dp else 4.dp)
    val gestures=if(removed)Modifier else Modifier.pointerInput(id){
        detectTapGestures(onLongPress={if(canAct)showMenu()})
    }.pointerInput(id){
        var ticked=false
        detectHorizontalDragGestures(onDragStart={ticked=false},onDragEnd={
            if(shift>=threshold&&canAct)currentReply()
            shift=0f
        },onDragCancel={shift=0f}){change,dx->
            if(canAct){
                change.consume()
                shift=(shift+dx).coerceIn(0f,threshold*1.35f)
                if(!ticked&&shift>=threshold){
                    ticked=true
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }
    }
    val time=remember(m.optString("createdAt")){
        runCatching{OffsetDateTime.parse(m.getString("createdAt")).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm"))}.getOrDefault("")
    }
    Box(Modifier.fillMaxWidth(),contentAlignment=if(mine)Alignment.CenterEnd else Alignment.CenterStart){
        Box(Modifier.fillMaxWidth(.88f).wrapContentWidth(if(mine)Alignment.End else Alignment.Start)){
            if(shift>0f)Icon(painterResource(R.drawable.ic_chat_reply),"Ответить",
                Modifier.align(Alignment.CenterStart).padding(start=6.dp).size(24.dp),tint=scheme.primary.copy(alpha=(shift/threshold).coerceAtMost(1f)))
            Column(Modifier.offset{androidx.compose.ui.unit.IntOffset(shift.toInt(),0)}.then(gestures)
                .background(if(mine)scheme.primary.copy(alpha=.11f).compositeOver(scheme.surface) else scheme.surface,shape)
                .padding(horizontal=12.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(m.optString("author"),fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp,color=scheme.primary,fontWeight=FontWeight.Medium)
                if(!removed)m.optJSONObject("replyTo")?.let{ChatQuote(it)}
                if(!removed&&m.optBoolean("hasPhoto")){
                    ChatImage(token,gid,id,cache,Modifier.widthIn(max=244.dp).fillMaxWidth().height(170.dp),onPhoto,{if(canAct)showMenu()})
                }
                if(removed||!m.optBoolean("hasPhoto")||m.optString("text")!="Фотография")
                    Text(if(removed)"Сообщение удалено" else m.optString("text"),fontSize=TrenDesignTokens.typeBody.sp,lineHeight=20.sp,
                        color=if(removed)scheme.onSurfaceVariant else scheme.onSurface)
                if(!removed)for(batch in reactions.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    for(r in batch){
                        val kind=r.optString("kind")
                        Text(chatReactions[kind].orEmpty()+" "+r.optInt("count"),fontSize=TrenDesignTokens.typeCaption.sp,
                            modifier=Modifier.background(scheme.primary.copy(alpha=if(chosen==kind).19f else .07f),RoundedCornerShape(16.dp))
                                .clickable(enabled=enabled){onReact(if(chosen==kind)null else kind)}.padding(horizontal=8.dp,vertical=4.dp))
                    }
                }
                Row(Modifier.align(Alignment.End),verticalAlignment=Alignment.CenterVertically){
                    Text(time,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=13.sp,color=scheme.onSurfaceVariant)
                    if(mine&&!removed){Spacer(Modifier.width(4.dp));ChatReceipt(receipt)}
                }
            }
            if(menu&&!removed)Dialog(onDismissRequest={menu=false}){
                TrenPopupWindowEffects(blur=false)
                Surface(modifier=Modifier.popupGlass(),shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp),
                    color=androidx.compose.ui.graphics.Color.Transparent){
                    Column(Modifier.width(242.dp).verticalScroll(rememberScrollState()).padding(6.dp)){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                            for((kind,emoji) in chatReactions)Box(Modifier.size(44.dp)
                                .background(scheme.primary.copy(alpha=if(kind==chosen).15f else 0f),RoundedCornerShape(22.dp))
                                .clickable(enabled=enabled){menu=false;onReact(if(kind==chosen)null else kind)},contentAlignment=Alignment.Center){
                                Text(emoji,fontSize=TrenDesignTokens.typeHeading.sp)
                            }
                        }
                        @Composable fun action(label:String,icon:Int,danger:Boolean=false,go:()->Unit){
                            HorizontalDivider(color=scheme.outline.copy(alpha=.2f),thickness=.5.dp)
                            val tint=if(danger)scheme.error else scheme.onSurface
                            Row(Modifier.fillMaxWidth().clickable(enabled=enabled){menu=false;go()}.padding(13.dp),
                                verticalAlignment=Alignment.CenterVertically){
                                Text(label,Modifier.weight(1f),color=tint,fontSize=TrenDesignTokens.typeBody.sp)
                                Icon(painterResource(icon),null,Modifier.size(21.dp),tint=tint)
                            }
                        }
                        action("Ответить",R.drawable.ic_chat_reply){onReply()}
                        if(moderator){
                            action(if(pinned==id)"Открепить" else "Закрепить",R.drawable.ic_chat_pin){onPin(Pair(if(pinned==id)null else id,pinned))}
                            action("Удалить",R.drawable.ic_chat_trash,true){onRemove()}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatImage(token:String,gid:String,id:Long,cache:android.util.LruCache<Long,Bitmap>,modifier:Modifier,onOpen:()->Unit,onHold:(()->Unit)?=null){
    var bitmap by remember(id){mutableStateOf(cache.get(id))}
    var failed by remember(id){mutableStateOf(false)}
    LaunchedEffect(id){
        if(bitmap==null)try{
            val image=withContext(Dispatchers.IO){NativeChatPhotos.decode(NativeApi.chatPhoto(token,gid,id).getString("jpeg"),true)}
            cache.put(id,image);bitmap=image
        }catch(e:CancellationException){throw e}
        catch(e:Exception){failed=true}
    }
    Box(modifier.clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .then(if(onHold==null)Modifier.clickable(onClick=onOpen) else Modifier.combinedClickable(hapticFeedbackEnabled=false,onLongClick=onHold,onClick=onOpen)),contentAlignment=Alignment.Center){
        bitmap?.let{Image(it.asImageBitmap(),"Фото",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}
            ?:Text(if(failed)"Фото недоступно" else "…",fontSize=TrenDesignTokens.typeCaption.sp)
    }
}

@Composable
private fun ChatReceipt(status:String){
    val label=when(status){"sending"->"Отправляется";"read"->"Все прочитали";"delivered"->"Доставлено всем";else->"Отправлено"}
    val color=if(status=="read")MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(19.dp,14.dp).semantics{contentDescription=label}){
        val w=1.55.dp.toPx()
        fun line(x:Float,y:Float,u:Float,v:Float)=drawLine(color,Offset(x.dp.toPx(),y.dp.toPx()),Offset(u.dp.toPx(),v.dp.toPx()),w,StrokeCap.Round)
        if(status=="sending"){
            drawCircle(color,5.6.dp.toPx(),style=Stroke(w))
            line(9.5f,4f,9.5f,7f);line(9.5f,7f,12f,8.5f)
        }else{
            line(1f,7f,5f,11f);line(5f,11f,12f,3f)
            if(status=="delivered"||status=="read"){line(9f,10f,10f,11f);line(10f,11f,17f,3f)}
        }
    }
}
