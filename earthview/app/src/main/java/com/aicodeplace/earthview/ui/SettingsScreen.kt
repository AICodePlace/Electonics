package com.aicodeplace.earthview.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.aicodeplace.earthview.EarthViewModel
import com.aicodeplace.earthview.Load

@OptIn(ExperimentalCoilApi::class)
@Composable
fun SettingsScreen(vm: EarthViewModel) {
    val ctx = LocalContext.current
    val openUrl = rememberOpenUrl()
    var nasa by remember { mutableStateOf(vm.settings.nasaKey) }
    var copId by remember { mutableStateOf(vm.settings.copernicusId) }
    var copSecret by remember { mutableStateOf(vm.settings.copernicusSecret) }
    var saved by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Text("Settings", Modifier.padding(16.dp), style = MaterialTheme.typography.headlineSmall)
        Text(
            "Everything works without any account. Two free keys add more: see the KEYS.md guide in the app's folder on GitHub.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
        )

        Section("Copernicus (optional, free)", "Unlocks recent real Sentinel-2 photos of a place") {
            Text("1. Make a free account. 2. In the Sentinel Hub dashboard open User settings → OAuth clients → Create. " +
                "3. Paste the client ID and the secret here (the secret is shown only once).", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { openUrl("https://dataspace.copernicus.eu/") }) { Text("Sign up") }
                TextButton(onClick = { openUrl("https://shapps.dataspace.copernicus.eu/dashboard/#/account/settings") }) { Text("OAuth clients") }
            }
            OutlinedTextField(copId, { copId = it; saved = false }, Modifier.fillMaxWidth(), label = { Text("Client ID") }, singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(copSecret, { copSecret = it; saved = false }, Modifier.fillMaxWidth(), label = { Text("Client secret") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.saveKeys(nasa, copId, copSecret); saved = true; vm.testCopernicus() },
                    enabled = copId.isNotBlank() && copSecret.isNotBlank()) { Text("Save and test") }
            }
            when (val t = vm.copTest) {
                Load.Idle -> {}
                Load.Loading -> Busy()
                is Load.Done -> Text("✅ ${t.value}", Modifier.padding(top = 6.dp), color = Color(0xFF22C55E))
                is Load.Failed -> ErrorText(t.message)
            }
        }

        Section("NASA API key (optional, free)", "Not needed: EPIC works without a key. With one, EPIC loads through api.nasa.gov.") {
            TextButton(onClick = { openUrl("https://api.nasa.gov/") }) { Text("Get a key at api.nasa.gov") }
            OutlinedTextField(nasa, { nasa = it; saved = false }, Modifier.fillMaxWidth(), label = { Text("NASA API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
        }

        Button(onClick = { vm.saveKeys(nasa, copId, copSecret); saved = true; vm.loadEpic() }, Modifier.padding(16.dp).fillMaxWidth()) {
            Text(if (saved) "Saved ✓" else "Save")
        }

        Section("Storage") {
            Text("Pictures and map tiles are cached on the phone so they open fast and use less data.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                ctx.imageLoader.memoryCache?.clear()
                ctx.imageLoader.diskCache?.clear()
                ctx.cacheDir.resolve("osmdroid").deleteRecursively()
                cleared = true
            }, Modifier.padding(top = 6.dp)) { Text(if (cleared) "Cache cleared ✓" else "Clear cached pictures") }
        }

        Section("Data sources (all free)") {
            listOf(
                "NASA EPIC — whole-Earth pictures from DSCOVR" to "https://epic.gsfc.nasa.gov/",
                "NASA GIBS / Worldview — VIIRS daily, GOES, Himawari, IMERG rain" to "https://worldview.earthdata.nasa.gov/",
                "EUMETSAT View — Meteosat MTG live images" to "https://view.eumetsat.int/",
                "Sentinel-2 cloudless by EOX (CC BY 4.0)" to "https://s2maps.eu/",
                "Copernicus Data Space — Sentinel-2 photos" to "https://dataspace.copernicus.eu/",
                "Open-Meteo — forecast and place search" to "https://open-meteo.com/",
                "OpenStreetMap — street map" to "https://www.openstreetmap.org/copyright",
            ).forEach { (label, url) ->
                TextButton(onClick = { openUrl(url) }) { Text(label, style = MaterialTheme.typography.bodySmall) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
