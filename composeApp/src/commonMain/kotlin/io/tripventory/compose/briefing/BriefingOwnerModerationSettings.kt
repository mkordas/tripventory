package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.BriefingModerationItemDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Owner controls exist only after the backend confirms authorization for the current login. */
@Composable
internal fun BriefingOwnerModerationSettings(unboundApi:TravelDataApi,accountNamespace:String) {
    val generation=LocalLoungeLoginGeneration.current
    val disconnected by OfflineMode.disconnected.collectAsState()
    if(disconnected)return
    key(unboundApi,accountNamespace,generation) {
        val api=remember(unboundApi,accountNamespace,generation){unboundApi.forLoungeAccount(accountNamespace,generation)}
        if (api != null) {
            val strings=LocalUiStrings.current; val scope=rememberCoroutineScope()
            var mounted by remember{mutableStateOf(true)}
            DisposableEffect(Unit){onDispose{mounted=false}}
            var allowed by remember{mutableStateOf(false)}
            var open by remember{mutableStateOf(false)}
            var busy by remember{mutableStateOf(false)}
            var filter by remember{mutableStateOf("")}
            var activeFilter by remember{mutableStateOf<String?>(null)}
            var rows by remember{mutableStateOf<List<BriefingModerationItemDto>?>(null)}
            var issue by remember{mutableStateOf<String?>(null)}
            fun current()=mounted&&!OfflineMode.disconnected.value
            LaunchedEffect(api){
                val result=cancellableRunCatching{api.briefingFlags()}
                currentCoroutineContext().ensureActive()
                if(current())allowed=result.getOrNull()?.ownerModeration==true
            }
            if (allowed && current()) {
                suspend fun refresh(query:String?):Boolean {
                    val result=cancellableRunCatching{api.briefingModerationQueue(query)}
                    currentCoroutineContext().ensureActive()
                    if(!current())return false
                    val value=result.getOrNull()?.takeIf{it.size<=200&&it.map{r->r.kind to r.id}.distinct().size==it.size}
                    if(value!=null){rows=value;activeFilter=query;return true}
                    rows=null;issue="briefing.lounge.read_failed"
                    if((result.exceptionOrNull() as? ApiCallException)?.statusCode in listOf(401,403)){allowed=false;open=false}
                    return false
                }
                fun load(){
                    if(!current()||busy||filter.isNotEmpty()&&filter.length!=3)return
                    open=true;busy=true;issue=null; rows=null
                    scope.launch{try{refresh(filter.takeIf{it.isNotBlank()})}finally{busy=false}}
                }
                fun moderate(item:BriefingModerationItemDto,action:String){
                    if(!current()||!allowed||busy||item.withdrawnByUser||rows?.none{it==item}!=false)return
                    busy=true;issue=null
                    scope.launch{
                        try{
                            val result=cancellableRunCatching{api.moderateBriefingItem(item.kind,item.id,BriefingModerationActionDto(action,item.version))}
                            currentCoroutineContext().ensureActive()
                            if(!current())return@launch
                            val code=(result.exceptionOrNull() as? ApiCallException)?.statusCode
                            if(code in listOf(401,403)){allowed=false;open=false;rows=null;return@launch}
                            if(result.isFailure)issue="briefing.moderation.refresh_required"
                            refresh(activeFilter)
                        }finally{busy=false}
                    }
                }
                Column(Modifier.fillMaxWidth().testTag("briefing-owner-moderation"),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(!open){OutlinedButton(onClick=::load,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("briefing-moderation-open")){Text(strings.text("briefing.moderation.title"))}}
                    else {
                        OutlinedTextField(filter,{filter=it.uppercase().filter{c->c in 'A'..'Z'||c in '0'..'9'}.take(3)},label={Text(strings.text("briefing.moderation.airport_filter"))},singleLine=true,enabled=!busy,
                            modifier=Modifier.fillMaxWidth().testTag("briefing-moderation-airport"))
                        OutlinedButton(onClick=::load,enabled=!busy&&(filter.isEmpty()||filter.length==3),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("briefing-moderation-refresh")){Text(strings.text("motion.editorial.refresh"))}
                        issue?.let{Text(strings.text(it),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)}
                        if(busy)Text(strings.text("briefing.lounge.loading"),style=MaterialTheme.typography.bodySmall)
                        rows?.let{BriefingModerationPanel(it,::moderate,busy=busy || filter.takeIf{v->v.isNotBlank()}!=activeFilter)}
                    }
                }
            }
        }
    }
}
