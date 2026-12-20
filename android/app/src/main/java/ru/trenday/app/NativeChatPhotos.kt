package ru.trenday.app

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream

internal object NativeChatPhotos {
    private const val maxInput=15*1024*1024
    private const val maxJpeg=524288
    fun prepare(resolver:ContentResolver,uri:Uri):String {
        val raw=resolver.openInputStream(uri)?.use{input->
            val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=maxInput);out.write(buffer,0,n)}
            out.toByteArray()
        }?:error("Image unavailable")
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(raw,0,raw.size,bounds)
        require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=50000000)
        val bitmap=if(Build.VERSION.SDK_INT>=28){
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(raw))){decoder,info,_->
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                val w=info.size.width;val h=info.size.height
                require(w>0&&h>0&&w.toLong()*h<=50000000)
                val scale=minOf(1.0,1280.0/maxOf(w,h))
                decoder.setTargetSize(maxOf(1,(w*scale).toInt()),maxOf(1,(h*scale).toInt()))
            }
        }else{
            var sample=1
            while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1280)sample*=2
            BitmapFactory.decodeByteArray(raw,0,raw.size,BitmapFactory.Options().apply{inSampleSize=sample})?:error("Image unavailable")
        }
        try{
            for(quality in listOf(82,70,55,40)){
                val out=ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.JPEG,quality,out))
                if(out.size()<=maxJpeg)return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
            }
            error("Image too large")
        }finally{bitmap.recycle()}
    }
    fun decode(encoded:String,preview:Boolean=false):Bitmap {
        require(encoded.length in 1..699052)
        val bytes=Base64.decode(encoded,Base64.DEFAULT)
        require(bytes.size in 1..maxJpeg)
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outWidth in 1..1280&&bounds.outHeight in 1..1280)
        val options=BitmapFactory.Options()
        if(preview)while(maxOf(bounds.outWidth,bounds.outHeight)/options.inSampleSize.coerceAtLeast(1)>640)
            options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)?:error("Image unavailable")
    }
}
