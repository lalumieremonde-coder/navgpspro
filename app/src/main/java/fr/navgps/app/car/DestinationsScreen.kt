package fr.navgps.app.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import fr.navgps.app.NavGpsApp

/** Destinations sur la voiture : favoris puis destinations récentes ; un appui lance le guidage. */
class DestinationsScreen(carContext: CarContext, private val app: NavGpsApp) : Screen(carContext) {
    private val vm = app.mapViewModel
    private var loading = false

    override fun onGetTemplate(): Template {
        val b = ListTemplate.Builder().setTitle("Destinations").setHeaderAction(Action.BACK)
        if (loading) return b.setLoading(true).build()
        val limit = runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST) }
            .getOrDefault(6).coerceAtLeast(1)
        val data = vm.places.value
        val items = ItemList.Builder()
        var n = 0
        for (f in data.favorites) {
            if (n >= limit) break
            val title = f.label.ifBlank { f.place.name }.ifBlank { "Favori" }
            items.addItem(Row.Builder().setTitle("★ $title").addText(if (f.fullTrip) "Trajet enregistré" else f.place.detail.ifBlank { f.category })
                .setOnClickListener { go(title) { vm.openFavorite(f) } }.build())
            n++
        }
        for (h in data.history) {
            if (n >= limit) break
            items.addItem(Row.Builder().setTitle(h.name.ifBlank { "Destination" }).apply { if (h.detail.isNotBlank()) addText(h.detail) }
                .setOnClickListener { go(h.name) { vm.pickHistory(h) } }.build())
            n++
        }
        if (n == 0) items.setNoItemsMessage("Aucune destination : choisissez-en une sur le téléphone, elle apparaîtra ici.")
        return b.setSingleList(items.build()).build()
    }

    private fun go(name: String, pick: () -> Unit) {
        loading = true
        invalidate()
        CarToast.makeText(carContext, "Calcul de l'itinéraire vers $name…", CarToast.LENGTH_SHORT).show()
        vm.startFromCar(pick, onError = { msg ->
            loading = false
            CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
            invalidate()
        })
        screenManager.pop()
    }
}
