package com.aicodeplace.imagegen.ui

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

/** Files: what you have made and kept. Gallery (photos and videos) and Stories (the kept ones), one switch apart. */
@Composable
fun FilesScreen(vm: AppViewModel) {
    val stories = vm.mode != "horror"  // no sex stories in horror mode
    val view = if (stories && vm.tab == Tab.LIBRARY) Tab.LIBRARY else Tab.GALLERY
    Column(Modifier.fillMaxSize()) {
        if (stories && !(view == Tab.LIBRARY && vm.libraryStory != null)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf(Tab.GALLERY to "Gallery", Tab.LIBRARY to "Stories").forEachIndexed { i, (t, label) ->
                    SegmentedButton(view == t, { vm.openFilesView(t) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }
        Box(Modifier.weight(1f)) { if (view == Tab.GALLERY) GalleryScreen(vm) else LibraryScreen(vm) }
    }
}
