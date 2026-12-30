package fr.navgps.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import fr.navgps.app.ui.map.MapScreen
import fr.navgps.app.ui.regions.RegionsScreen
import fr.navgps.app.ui.settings.SettingsScreen
import fr.navgps.app.ui.splash.SplashScreen
import fr.navgps.app.ui.theme.NavGpsTheme

class MainActivity : ComponentActivity() {
    private var openRegions by androidx.compose.runtime.mutableStateOf(false)
    private var openRides by androidx.compose.runtime.mutableStateOf(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(fr.navgps.app.data.MapUpdates.EXTRA_REGIONS, false)) openRegions = true
        if (intent.getBooleanExtra(EXTRA_OPEN_RIDES, false)) openRides = true
    }

    override fun onDestroy() {
        super.onDestroy()
        // Application quittée : le guidage en cours continue (notification) ; sinon le GPS est coupé
        // (sauf si l'écran de la voiture est ouvert)
        if (isFinishing) { (application as NavGpsApp).phoneUi = false; (application as NavGpsApp).releaseGpsIfIdle() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen() // écran système (Android 12+) puis écran animé avec l'image NavGPS
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        (application as NavGpsApp).phoneUi = true
        openRegions = intent?.getBooleanExtra(fr.navgps.app.data.MapUpdates.EXTRA_REGIONS, false) == true
        openRides = intent?.getBooleanExtra(EXTRA_OPEN_RIDES, false) == true
        (application as NavGpsApp).mapUpdates.resumePendingIfReady()
        setContent {
            NavGpsTheme {
                var crash by remember { mutableStateOf(CrashReporter.takePending(this@MainActivity)) }
                crash?.let { report ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { crash = null },
                        title = { androidx.compose.material3.Text("NavGPS Pro s'est fermé la dernière fois") },
                        text = { androidx.compose.material3.Text("Un rapport technique a été enregistré. Partagez-le (par exemple en le copiant dans le projet) pour que le problème soit corrigé.") },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                startActivity(android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "Rapport de plantage NavGPS Pro")
                                        .putExtra(android.content.Intent.EXTRA_TEXT, report), "Partager le rapport"))
                                crash = null
                            }) { androidx.compose.material3.Text("Partager le rapport") }
                        },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { crash = null }) { androidx.compose.material3.Text("Ignorer") } },
                    )
                }
                var showSplash by remember { mutableStateOf(savedInstanceState == null) }
                if (showSplash) {
                    SplashScreen(onFinished = { showSplash = false })
                } else {
                    val nav = rememberNavController()
                    NavHost(
                        navController = nav, startDestination = "map",
                        enterTransition = { slideInHorizontally(tween(320)) { it / 3 } + fadeIn(tween(320)) },
                        exitTransition = { fadeOut(tween(200)) },
                        popEnterTransition = { fadeIn(tween(250)) },
                        popExitTransition = { slideOutHorizontally(tween(300)) { it / 3 } + fadeOut(tween(300)) },
                    ) {
                        composable("map") {
                            MapScreen(
                                onOpenSettings = { nav.navigate("settings") },
                                onOpenRegions = { nav.navigate("regions") },
                                onOpenRides = { nav.navigate("rides") },
                                onOpenTrips = { nav.navigate("trips") },
                            )
                        }
                        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }, onOpenTrips = { nav.navigate("trips") }) }
                        composable("trips") { fr.navgps.app.ui.trips.TripsScreen(onBack = { nav.popBackStack() }, onOpenMap = { nav.popBackStack("map", inclusive = false) }) }
                        composable("regions") { RegionsScreen(onBack = { nav.popBackStack() }) }
                        composable("rides") { fr.navgps.app.ui.rides.RidesScreen(onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("ride/$id") }) }
                        composable("ride/{id}") { e -> fr.navgps.app.ui.rides.RideDetailScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }) }
                    }
                    // Notification « mise à jour des cartes » : ouvrir directement les cartes hors ligne
                    androidx.compose.runtime.LaunchedEffect(openRegions) {
                        if (openRegions) { openRegions = false; nav.navigate("regions") }
                    }
                    androidx.compose.runtime.LaunchedEffect(openRides) {
                        if (openRides) { openRides = false; nav.navigate("rides") { launchSingleTop = true } }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_RIDES = "open_rides"
    }
}
