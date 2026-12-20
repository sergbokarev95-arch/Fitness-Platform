package ru.trenday.app

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.*

private const val lifetime=60*60*1000L
internal fun expireSharedPhotos(context:Context){
    File(context.cacheDir,"chat-share").listFiles()?.filter{it.lastModified()<System.currentTimeMillis()-lifetime}
        ?.forEach{it.delete()}
}

private fun sharePhoto(context:Context,bytes:ByteArray):Intent {
    val directory=File(context.cacheDir,"chat-share").apply{mkdirs()}
    val file=File.createTempFile("TrenDay-", ".jpg",directory)
    file.writeBytes(bytes)
    val uri=FileProvider.getUriForFile(context,context.packageName+".chatphotos",file)
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({file.delete()},lifetime)
    return Intent.createChooser(Intent(Intent.ACTION_SEND).apply{
        type="image/jpeg"
        putExtra(Intent.EXTRA_STREAM,uri)
        clipData=ClipData.newUri(context.contentResolver,"Фотография",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    },null)
}

private fun savePhoto(context:Context,bytes:ByteArray){
    val resolver=context.contentResolver
    val values=ContentValues().apply{
        put(MediaStore.Images.Media.DISPLAY_NAME,"TrenDay-"+System.currentTimeMillis()+".jpg")
        put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/TrenDay")
        put(MediaStore.Images.Media.IS_PENDING,1)
    }
    val uri=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
    try{
        checkNotNull(resolver.openOutputStream(uri)).use{it.write(bytes)}
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING,0)
        check(resolver.update(uri,values,null,null)==1)
    }catch(e:Exception){
        resolver.delete(uri,null,null)
        throw e
    }
}

@Composable
internal fun ChatPhotoViewer(bitmap:Bitmap,jpeg:String,close:()->Unit){
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        val context=LocalContext.current
        val scope=rememberCoroutineScope()
        var working by remember{mutableStateOf(false)}
        fun export(share:Boolean){
            if(working)return
            working=true
            scope.launch{
                try{
                    val intent=withContext(Dispatchers.IO){
                        val bytes=Base64.decode(jpeg,Base64.DEFAULT)
                        if(share)sharePhoto(context,bytes) else {savePhoto(context,bytes);null}
                    }
                    if(intent!=null)context.startActivity(intent)
                    else Toast.makeText(context,"Фото сохранено в галерею",Toast.LENGTH_SHORT).show()
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    Toast.makeText(context,if(share)"Не удалось поделиться фото" else "Не удалось сохранить фото",Toast.LENGTH_SHORT).show()
                }finally{working=false}
            }
        }
        CompositionLocalProvider(LocalTrenControlBackdrop provides null){
            Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()){
                var scale by remember(bitmap){mutableFloatStateOf(1f)}
                var offset by remember(bitmap){mutableStateOf(Offset.Zero)}
                Image(bitmap.asImageBitmap(),"Фото из группового чата",Modifier.fillMaxSize().clipToBounds()
                    .pointerInput(bitmap){
                        detectTransformGestures{_,pan,zoom,_->
                            scale=(scale*zoom).coerceIn(1f,5f)
                            val fit=minOf(size.width.toFloat()/bitmap.width,size.height.toFloat()/bitmap.height)
                            val dx=maxOf(0f,(bitmap.width*fit*scale-size.width)/2)
                            val dy=maxOf(0f,(bitmap.height*fit*scale-size.height)/2)
                            offset=Offset((offset.x+pan.x).coerceIn(-dx,dx),(offset.y+pan.y).coerceIn(-dy,dy))
                        }
                    }.graphicsLayer{scaleX=scale;scaleY=scale;translationX=offset.x;translationY=offset.y})
                Row(Modifier.align(Alignment.TopEnd).padding(12.dp)){
                    TrenIconButton(R.drawable.ic_chat_close,"Закрыть фото",close)
                }
                Row(Modifier.align(Alignment.BottomCenter).padding(12.dp),horizontalArrangement=Arrangement.spacedBy(16.dp)){
                    TrenIconButton(R.drawable.ic_chat_save,"Сохранить в галерею",{export(false)},!working)
                    TrenIconButton(R.drawable.ic_chat_share,"Поделиться",{export(true)},!working)
                }
            }
        }
    }
}
