package com.pudding.scan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pudding.scan.AppViewModel
import com.pudding.scan.ui.theme.AppBg

@Composable
fun AppNav(vm: AppViewModel) {
    val nav = rememberNavController()

    NavHost(navController = nav, startDestination = "splash") {
        composable("splash") {
            SplashScreen {
                nav.navigate("home") {
                    popUpTo("splash") { inclusive = true }
                }
            }
        }
        composable("home") {
            TabPage(0, nav) {
                HomeScreen(
                    onScan = {
                        vm.beginScan()
                        nav.navigate("camera")
                    },
                    onTool = { tool -> nav.navigate("tool/$tool") },
                    onOpenDoc = { nav.navigate("files") }
                )
            }
        }
        composable("files") {
            TabPage(1, nav) {
                FilesScreen(
                    vm = vm,
                    onOpen = { id -> nav.navigate("doc/$id") },
                    onScan = {
                        vm.beginScan()
                        nav.navigate("camera")
                    }
                )
            }
        }
        composable("mine") {
            TabPage(2, nav) { MineScreen(vm) }
        }
        composable("camera") {
            BackHandler {
                vm.cancelSession()
                nav.popBackStack()
            }
            CameraScreen(
                vm = vm,
                onClose = {
                    vm.cancelSession()
                    nav.popBackStack()
                },
                onNext = { nav.navigate("crop") }
            )
        }
        composable("crop") {
            CropScreen(
                vm = vm,
                onClose = {
                    vm.cancelSession()
                    nav.popBackStack("home", false)
                },
                onNext = { nav.navigate("filter") },
                onRetake = { nav.popBackStack() }
            )
        }
        composable("filter") {
            FilterScreen(
                vm = vm,
                onClose = {
                    vm.cancelSession()
                    nav.popBackStack("home", false)
                },
                onRetake = { nav.popBackStack() },
                onDone = {
                    val docId = vm.currentDocId()
                    val next = vm.takeNextPending()
                    if (next != null) {
                        vm.currentDraft = next
                        vm.currentQuad = null
                        nav.navigate("crop") {
                            popUpTo("home") { inclusive = false }
                        }
                    } else {
                        vm.endSession()
                        nav.navigate("doc/$docId") {
                            popUpTo("home") { inclusive = false }
                        }
                    }
                }
            )
        }
        composable(
            "doc/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val docId = entry.arguments?.getString("id") ?: return@composable
            DocScreen(
                vm = vm,
                docId = docId,
                onBack = { nav.popBackStack() },
                onAdd = {
                    vm.beginScanFor(docId)
                    nav.navigate("camera")
                },
                onOcr = { nav.navigate("ocr/$docId") }
            )
        }
        composable(
            "ocr/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val docId = entry.arguments?.getString("id") ?: return@composable
            OcrScreen(vm = vm, docId = docId, onBack = { nav.popBackStack() })
        }
        composable(
            "tool/{tool}",
            arguments = listOf(navArgument("tool") { type = NavType.StringType })
        ) { entry ->
            val tool = entry.arguments?.getString("tool") ?: "text"
            if (tool == "more") {
                MoreToolsScreen(onBack = { nav.popBackStack() }, onTool = { nav.navigate("tool/$it") })
            } else {
                ToolScreen(vm = vm, tool = tool, onBack = { nav.popBackStack() })
            }
        }
    }
}

@Composable
private fun TabPage(index: Int, nav: NavHostController, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(AppBg).statusBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxSize()) { content() }
        BottomNav(current = index) { target ->
            val route = when (target) {
                0 -> "home"
                1 -> "files"
                else -> "mine"
            }
            if (target != index) {
                nav.navigate(route) {
                    popUpTo("home") { inclusive = target == 0 }
                    launchSingleTop = true
                }
            }
        }
    }
}
