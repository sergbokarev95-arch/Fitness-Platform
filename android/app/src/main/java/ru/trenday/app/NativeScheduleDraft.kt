package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RowScope.DraftOption(label:String,chosen:Boolean,busy:Boolean,onClick:()->Unit){
    val scheme=MaterialTheme.colorScheme
    Surface(onClick=onClick,enabled=!busy,shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
        color=if(chosen)scheme.primaryContainer else scheme.surfaceVariant,
        modifier=Modifier.weight(1f).heightIn(min=44.dp).semantics{selected=chosen}){
        Box(Modifier.padding(10.dp),contentAlignment=Alignment.Center){
            Text(label,color=if(chosen)scheme.onPrimaryContainer else scheme.onSurface,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeCaption.sp)
        }
    }
}
