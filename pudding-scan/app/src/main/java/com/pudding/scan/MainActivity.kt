package com.pudding.scan

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.pudding.scan.ui.AppNav
import com.pudding.scan.ui.theme.PuddingTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PuddingTheme(brand = vm.brand) {
                AppNav(vm)
            }
        }
    }
}
