package com.garminanalysis.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garminanalysis.app.AppViewModel
import com.garminanalysis.app.ui.coach.CoachScreen
import com.garminanalysis.app.ui.data.ActivitiesScreen
import com.garminanalysis.app.ui.data.DataScreen
import com.garminanalysis.app.ui.data.DetailScreen
import com.garminanalysis.app.ui.settings.SettingsScreen

@Composable
fun GarminApp(vm: AppViewModel = viewModel()) {
    // Must be saveable/remembered — bare mutableIntStateOf resets to 0 on every recomposition.
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var activityListOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val openActivities = { activityListOpen = true }
    LaunchedEffect(vm.statusMessage) {
        val msg = vm.statusMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(msg)
        vm.clearStatus()
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { activityListOpen = false; tab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "今天") },
                    label = { Text("今天") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { activityListOpen = false; tab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = "详情") },
                    label = { Text("详情") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { activityListOpen = false; tab = 2 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "教练") },
                    label = { Text("教练") },
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { activityListOpen = false; tab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置") },
                )
            }
        },
    ) { padding ->
        if (activityListOpen) {
            ActivitiesScreen(
                vm = vm,
                onBack = { activityListOpen = false },
                modifier = Modifier.padding(padding),
            )
        } else {
            when (tab) {
                0 -> DataScreen(vm, Modifier.padding(padding), onOpenActivities = openActivities)
                1 -> DetailScreen(vm, Modifier.padding(padding), onOpenActivities = openActivities)
                2 -> CoachScreen(vm, Modifier.padding(padding))
                else -> SettingsScreen(vm, Modifier.padding(padding))
            }
        }
    }
}
