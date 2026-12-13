package fr.navgps.tools;

import com.graphhopper.GHRequest;
import com.graphhopper.GHResponse;
import com.graphhopper.GraphHopper;
import com.graphhopper.GraphHopperConfig;
import com.graphhopper.config.CHProfile;
import com.graphhopper.config.Profile;
import com.graphhopper.util.shapes.BBox;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * Construit le graphe de routage GraphHopper hors ligne pour une région.
 * Usage : GraphBuilder <fichier.osm.pbf> <dossier_sortie>
 *
 * La configuration (encodeurs, profils, CH) doit rester IDENTIQUE à celle de
 * l'application : fr.navgps.app.routing.GraphHopperSetup.
 */
public class GraphBuilder {

    public static GraphHopperConfig config(String graphDir) {
        GraphHopperConfig cfg = new GraphHopperConfig();
        cfg.putObject("graph.location", graphDir);
        cfg.putObject("graph.flag_encoders", "car,foot");
        cfg.putObject("graph.encoded_values", "road_class,road_environment,max_speed,roundabout");
        cfg.putObject("graph.dataaccess", "RAM_STORE");
        cfg.putObject("import.osm.ignored_highways", "");
        cfg.setProfiles(Arrays.asList(
                new Profile("car").setVehicle("car").setWeighting("fastest").setTurnCosts(false),
                new Profile("foot").setVehicle("foot").setWeighting("fastest").setTurnCosts(false)));
        cfg.setCHProfiles(Arrays.asList(new CHProfile("car"), new CHProfile("foot")));
        return cfg;
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("Usage: GraphBuilder <region.osm.pbf> <graph_output_dir>");
            System.exit(2);
        }
        String pbf = args[0];
        String out = args[1];
        if (new File(out).exists()) {
            System.err.println("Le dossier de sortie existe déjà : " + out + " (supprimez-le d'abord)");
            System.exit(3);
        }
        GraphHopperConfig cfg = config(out);
        cfg.putObject("datareader.file", pbf);
        GraphHopper hopper = new GraphHopper().init(cfg);
        long t = System.currentTimeMillis();
        hopper.importOrLoad();
        System.out.println("Graphe construit en " + (System.currentTimeMillis() - t) / 1000 + " s");

        // Petit test de cohérence : itinéraire entre deux points du centre de la région.
        BBox b = hopper.getGraphHopperStorage().getBounds();
        double lat = (b.minLat + b.maxLat) / 2, lon = (b.minLon + b.maxLon) / 2;
        for (String p : new String[]{"car", "foot"}) {
            GHResponse r = hopper.route(new GHRequest(lat, lon, lat + 0.02, lon + 0.02)
                    .setProfile(p).setLocale(Locale.FRENCH));
            System.out.println("Test " + p + " : " + (r.hasErrors() ? r.getErrors()
                    : String.format(Locale.FRENCH, "%.1f km, %d instructions",
                    r.getBest().getDistance() / 1000, r.getBest().getInstructions().size())));
        }
        hopper.close();
    }
}
