@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.tvled.R

/** Apps with a scene of their own: ◀ ▶ pick "as usual" or a scene for each. */
@Composable
fun AppsScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadApps() }
    val apps by vm.apps.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(apps != null) { if (!apps.isNullOrEmpty()) runCatching { first.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp)) {
        Text(stringResource(R.string.apps), style = MaterialTheme.typography.displaySmall)
        Gap(6)
        Text(stringResource(R.string.apps_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
        Gap(20)
        val list = apps
        if (list == null) {
            Text(stringResource(R.string.apps_loading), color = Muted, style = MaterialTheme.typography.titleMedium)
        } else {
            LazyColumn(
                Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = RowGap,
            ) {
                itemsIndexed(list, key = { _, a -> a.pkg }) { i, app ->
                    val scene = s.appScenes[app.pkg]
                    ValueRow(
                        title = app.label,
                        value = stringResource(scene?.title ?: R.string.apps_as_usual),
                        hint = if (scene == null) null else stringResource(R.string.apps_scene_hint),
                        modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    ) { d -> vm.stepApp(app.pkg, d) }
                }
            }
        }
    }
}
