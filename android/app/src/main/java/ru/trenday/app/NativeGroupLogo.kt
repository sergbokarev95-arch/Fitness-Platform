package ru.trenday.app

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.ByteArrayOutputStream

internal object NativeGroupLogo {
    private const val maxInput=15*1024*1024
    fun prepare(resolver:ContentResolver,uri:Uri):String {
        val raw=resolver.openInputStream(uri)?.use{input->
            val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=maxInput);out.write(buffer,0,n)}
            out.toByteArray()
        }?:error("Image unavailable")
        val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(raw))){decoder,info,_->
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            val w=info.size.width;val h=info.size.height
            require(w>0&&h>0&&w.toLong()*h<=50000000)
            val scale=minOf(1.0,256.0/maxOf(w,h))
            decoder.setTargetSize(maxOf(1,(w*scale).toInt()),maxOf(1,(h*scale).toInt()))
        }
        try{
            val out=ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
            require(out.size() in 1..524288)
            return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
        }finally{bitmap.recycle()}
    }
    fun decode(encoded:String):Bitmap {
        require(encoded.length in 1..699052)
        val raw=Base64.decode(encoded,Base64.DEFAULT)
        require(raw.size in 1..524288)
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(raw,0,raw.size,bounds)
        require(bounds.outWidth in 1..256&&bounds.outHeight in 1..256)
        return BitmapFactory.decodeByteArray(raw,0,raw.size)?:error("Image unavailable")
    }
    fun value(profile:JSONObject?):String=profile?.takeUnless{it.isNull("logo")}?.optString("logo").orEmpty()
}

@Composable
internal fun NativeGroupLogoView(encoded:String,modifier:Modifier=Modifier){
    val bitmap=remember(encoded){runCatching{NativeGroupLogo.decode(encoded)}.getOrNull()}
    if(bitmap!=null){
        Surface(shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),color=MaterialTheme.colorScheme.surfaceVariant,modifier=modifier.size(76.dp)){
            Image(bitmap=bitmap.asImageBitmap(),contentDescription="Логотип группы",contentScale=ContentScale.Fit,modifier=Modifier.padding(3.dp).fillMaxSize())
        }
    }
}

@Composable
internal fun NativeGroupProfileSummary(profile:JSONObject){
    val gym=profile.optString("gym")
    val address=profile.optString("address")
    val logo=NativeGroupLogo.value(profile)
    if(gym.isNotBlank()||address.isNotBlank()||logo.isNotBlank()){
        Surface(shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth()){
            Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                if(logo.isNotBlank())NativeGroupLogoView(logo)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    if(gym.isNotBlank())Text(gym,fontWeight=FontWeight.Medium)
                    if(address.isNotBlank())Text(address,fontSize=TrenDesignTokens.typeCaption.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
