package ru.trenday.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The same brand, theme and minimal startup states as the web account shell. */
@Composable
internal fun TrenStartupScreen(error:String?=null,onRetry:(()->Unit)?=null,onLogout:(()->Unit)?=null){
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
        contentAlignment=Alignment.Center){
        Column(Modifier.widthIn(max=320.dp).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Image(painterResource(R.drawable.ic_trenday),contentDescription=null,
                modifier=Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)))
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("Tren",color=MaterialTheme.colorScheme.onBackground,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,
                    letterSpacing=(-.8).sp)
                Text("Day",color=MaterialTheme.colorScheme.primary,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,
                    letterSpacing=(-.8).sp)
            }
            if(error==null){
                Spacer(Modifier.height(6.dp))
                CircularProgressIndicator(modifier=Modifier.size(22.dp),color=MaterialTheme.colorScheme.primary,
                    strokeWidth=2.dp,trackColor=MaterialTheme.colorScheme.surfaceVariant)
            }else{
                Text("Не удалось подключиться",fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                Text(error,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp,textAlign=TextAlign.Center)
                if(onRetry!=null)ShellButton("Повторить",onRetry,primary=true)
                if(onLogout!=null)ShellButton("Выйти из аккаунта",onLogout,danger=true)
            }
        }
    }
}
