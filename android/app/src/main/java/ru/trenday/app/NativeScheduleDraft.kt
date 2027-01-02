package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RowScope.DraftOption(label:String,chosen:Boolean,busy:Boolean,onClick:()->Unit){
    val scheme=MaterialTheme.colorScheme
    TrenGlassAction(onClick=onClick,enabled=!busy,selectionFill=chosen,
        modifier=Modifier.weight(1f).semantics{selected=chosen},
        contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),minHeight=44.dp){
        Text(label,color=if(chosen)scheme.primary else scheme.onSurface,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeCaption.sp)
    }
}
