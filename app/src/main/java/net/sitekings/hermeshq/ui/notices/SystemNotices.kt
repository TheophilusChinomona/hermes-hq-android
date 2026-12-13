package net.sitekings.hermeshq.ui.notices

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.links.ConnectLinkRule
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

/**
 * What the system hands HQ while signed in, over the tabs and chats: the reply peek, the reconnect notice, a link's
 * notice, the "<bot> is using its browser / screen" notice, "Add a Gateway?" for a connect link, and the "Send to" sheet for a share.
 */
@Composable
fun BoxScope.SystemNotices(model: AppModel) {
    SharePickerHost(model)
    ConnectionNoticeHost(model)
    LinkNoticeHost(model)
    PresenceNoticeHost(model)
    ReplyPeekHost(model)
    val ask by model.connectAsk.collectAsState()
    ask?.let { address ->
        HQAlertDialog(
            onDismissRequest = { model.connectAsk.value = null },
            title = { Text(ConnectLinkRule.ADD_TITLE) },
            text = { Text(address) },
            confirmButton = { HQAlertButton(onClick = { model.continueConnect() }) { Text(ConnectLinkRule.CONTINUE) } },
            dismissButton = { HQAlertButton(onClick = { model.connectAsk.value = null }) { Text(ConnectLinkRule.CANCEL) } },
        )
    }
}
