package fr.navgps.app.map

import androidx.annotation.DrawableRes
import fr.navgps.app.R

/** Icônes de véhicule proposées pour le marqueur de position. */
enum class CarIcon(@DrawableRes val res: Int, val label: String) {
    CYAN_SEDAN(R.drawable.car_cyan_sedan, "Berline cyan"),
    NEON_EV(R.drawable.car_neon_ev, "Électrique néon"),
    ORANGE_SPORT(R.drawable.car_orange_sport, "Sportive orange"),
    RED_COUPE(R.drawable.car_red_coupe, "Coupé rouge"),
    WHITE_SUV(R.drawable.car_white_suv, "SUV blanc"),
    DARK_VAN(R.drawable.car_dark_van, "Van ardoise"),
    ARROW(R.drawable.car_arrow, "Flèche lumineuse"),
}
