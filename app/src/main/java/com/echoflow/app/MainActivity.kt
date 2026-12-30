package com.echoflow.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.echoflow.app.ui.navigation.EchoAppRoot

class MainActivity : ComponentActivity() {
    private val launchRouteState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        launchRouteState.value = intent?.getStringExtra(EXTRA_ROUTE)
        setContent {
            val app = application as EchoApplication
            EchoAppRoot(
                app = app,
                pendingLaunchRoute = launchRouteState.value,
                onLaunchRouteConsumed = { launchRouteState.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchRouteState.value = intent.getStringExtra(EXTRA_ROUTE)
    }

    companion object {
        const val EXTRA_ROUTE = "echoflow_extra_route"
        const val ROUTE_PHOTO = "photo"
        const val ROUTE_TODAY_PODCAST = "today_podcast"
        const val ROUTE_LIVE_CAPTION = "live_caption"
    }
}
