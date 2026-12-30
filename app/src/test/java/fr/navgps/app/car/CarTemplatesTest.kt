package fr.navgps.app.car

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Alert
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.graphics.drawable.IconCompat
import org.junit.Test
import java.util.TimeZone

/** Les modèles construits pour la voiture respectent les règles de la bibliothèque Car App (sinon exception). */
class CarTemplatesTest {
    private val icon = CarIcon.Builder(IconCompat.createWithResource(null, "fr.navgps.pro", 0x7f080001)).build()

    @Test fun navigationTemplateIsValid() {
        val actions = ActionStrip.Builder().addAction(Action.Builder().setTitle("Arrêter").setOnClickListener {}.build()).build()
        val map = ActionStrip.Builder().addAction(Action.PAN)
            .addAction(Action.Builder().setIcon(icon).setOnClickListener {}.build())
            .addAction(Action.Builder().setIcon(icon).setOnClickListener {}.build())
            .addAction(Action.Builder().setIcon(icon).setOnClickListener {}.build()).build()
        val lane = Lane.Builder().addDirection(LaneDirection.create(LaneDirection.SHAPE_STRAIGHT, true)).build()
        val step = Step.Builder("Tournez à droite").setRoad("Rue X")
            .setManeuver(Maneuver.Builder(Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW).setRoundaboutExitNumber(2).setIcon(icon).build())
            .addLane(lane).setLanesImage(icon).build()
        val next = Step.Builder("Puis").setManeuver(Maneuver.Builder(Maneuver.TYPE_ROUNDABOUT_EXIT_CCW).setIcon(icon).build()).build()
        val ri = RoutingInfo.Builder().setCurrentStep(step, Distance.create(350.0, Distance.UNIT_METERS)).setNextStep(next).build()
        val te = TravelEstimate.Builder(Distance.create(12.3, Distance.UNIT_KILOMETERS_P1), DateTimeWithZone.create(System.currentTimeMillis(), TimeZone.getDefault()))
            .setRemainingTimeSeconds(600).setRemainingTimeColor(CarColor.GREEN).build()
        NavigationTemplate.Builder().setActionStrip(actions).setMapActionStrip(map).setNavigationInfo(ri).setDestinationTravelEstimate(te).build()
        NavigationTemplate.Builder().setActionStrip(actions).setNavigationInfo(RoutingInfo.Builder().setLoading(true).build()).build()
        NavigationTemplate.Builder().setActionStrip(actions).setNavigationInfo(MessageInfo.Builder("Vous êtes arrivé").setText("X").build()).build()
        Alert.Builder(1, CarText.create("Vous suivez un autre chemin ?"), 20_000).setSubtitle(CarText.create("Sans choix"))
            .addAction(Action.Builder().setTitle("Itinéraire prévu").setOnClickListener {}.build())
            .addAction(Action.Builder().setTitle("Ma direction").setOnClickListener {}.build()).build()
    }
}
