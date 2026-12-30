package fr.navgps.app.car

import android.content.Intent
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import fr.navgps.app.NavGpsApp

/** Point d'entrée Android Auto : NavGPS Pro apparaît parmi les applications de navigation de la voiture. */
class NavCarAppService : CarAppService() {
    // Application installée hors Play Store : tous les systèmes Android Auto sont acceptés
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = NavCarSession()
}

class NavCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        val app = carContext.applicationContext as NavGpsApp
        val surface = CarMapSurface(carContext, app)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(surface)
        app.carUi = true
        // GPS (si l'autorisation a été donnée sur le téléphone)
        if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) app.mapViewModel.startLocation()
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                surface.release()
                app.carUi = false
                app.releaseGpsIfIdle()
            }
        })
        return NavCarScreen(carContext, app, surface)
    }
}
