package com.aicodeplace.imagegen.ui

import com.aicodeplace.imagegen.core.noStories
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab

/** Files: what you have made and kept. Gallery (photos and videos), Stories (the kept ones), Cast, and the LoRA explorer, one switch apart. */
@Composable
fun FilesScreen(vm: AppViewModel) {
    val stories = !noStories(vm.mode)  // no sex stories in horror mode
    val view = if (vm.tab == Tab.CAST) Tab.CAST else if (vm.tab == Tab.LORAS) Tab.LORAS else if (stories && vm.tab == Tab.LIBRARY) Tab.LIBRARY else Tab.GALLERY
    Column(Modifier.fillMaxSize()) {
        if (!(view == Tab.LIBRARY && vm.libraryStory != null)) {
            val views = listOfNotNull(Tab.GALLERY to "Gallery", if (stories) Tab.LIBRARY to "Stories" else null, Tab.CAST to "Cast", Tab.LORAS to "LoRAs")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                views.forEachIndexed { i, (t, label) ->
                    SegmentedButton(view == t, { vm.openFilesView(t) }, SegmentedButtonDefaults.itemShape(i, views.size)) { Text(label) }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            when (view) { Tab.GALLERY -> GalleryScreen(vm); Tab.CAST -> CastScreen(vm); Tab.LORAS -> LoraScreen(vm); else -> LibraryScreen(vm) }
        }
    }
}
