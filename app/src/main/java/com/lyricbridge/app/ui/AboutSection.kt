package com.lyricbridge.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lyricbridge.app.BuildConfig
import com.lyricbridge.app.R

private const val FORK_REPO = "Fuku856/lyricbridge"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val LRCLIB_URL = "https://lrclib.net"

/** 設定のいちばん下に置く、バージョンとクレジット。 */
@Composable
fun AboutSection() {
    Group(stringResource(R.string.about_title)) {
        RowText(
            stringResource(R.string.app_name),
            "v${BuildConfig.VERSION_NAME}  ·  by Fuku856",
            Modifier.fillMaxWidth().padding(RowPadding),
        )
        GroupDivider()
        LinkRow(painterResource(R.drawable.ic_github), "GitHub", FORK_REPO, "https://github.com/$FORK_REPO")
        GroupDivider()
        LinkRow(rememberVectorPainter(Icons.Outlined.Lyrics), stringResource(R.string.about_data), "lrclib.net", LRCLIB_URL)
        GroupDivider()
        LinkRow(rememberVectorPainter(Icons.Outlined.Balance), stringResource(R.string.about_license), "GNU GPL v3.0", LICENSE_URL)
    }
}

/** 行のどこを押してもブラウザーで開くリンク。 */
@Composable
private fun LinkRow(icon: Painter, title: String, desc: String, url: String) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable { ctx.openUrl(url) }.padding(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        HSpace(16)
        RowText(title, desc, Modifier.weight(1f))
        HSpace(16)
        Icon(
            Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
