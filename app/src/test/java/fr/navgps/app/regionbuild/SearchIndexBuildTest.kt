package fr.navgps.app.regionbuild

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SearchIndexBuildTest {
    @Test fun andorra() {
        val pbf = File(System.getProperty("user.home"), "testdata/andorra.osm.pbf")
        val ban = File(System.getProperty("java.io.tmpdir"), "adresses-test.csv")
        ban.writeText("id;id_fantoir;numero;rep;nom_voie;code_postal;code_insee;nom_commune;code_insee_ancienne_commune;nom_ancienne_commune;x;y;lon;lat\n" +
            "x;;12;bis;Rue de Test;66000;66136;Perpignan;;;0;0;2.89;42.69\n")
        val rows = ArrayList<String>()
        val sink = object : SearchSink {
            override fun add(name: String, detail: String, kind: String, category: String?, lat: Double, lon: Double, extra: String) {
                rows += "$kind|$category|$name|$detail|%.4f,%.4f".format(lat, lon)
            }
        }
        val b = SearchIndexBuild(pbf, listOf(ban), sink)
        b.run()
        println(b.stats)
        rows.groupBy { it.substringBefore('|') }.forEach { (k, v) -> println("$k ${v.size} ex: ${v.take(3)}") }
        assertTrue(rows.any { it.startsWith("city|") && it.contains("Andorre-la-Vieille") })
        assertTrue(rows.any { it.startsWith("address|") && it.contains("12bis Rue de Test") })
        assertTrue(rows.count { it.startsWith("street|") } > 50)
        assertTrue(rows.count { it.startsWith("poi|") } > 50)
        // 1.2 : services publics, enseignement, entreprises, avec leur type dans le détail
        val byCat = rows.filter { it.startsWith("poi|") }.groupBy { it.split('|')[1] }
        byCat.forEach { (c, v) -> println("  $c ${v.size} ex: ${v.take(2)}") }
        assertTrue(rows.any { it.startsWith("poi|public|") && it.contains("|Bureau de poste · ") })
        assertTrue(rows.any { it.startsWith("poi|public|") && it.contains("|Police / gendarmerie · ") })
        // Catégories d'entreprises, d'écoles et de sites (jeu d'étiquettes minimal, hors fichier de test)
        assertTrue(SearchIndexBuild.poiCategory(mapOf("office" to "company")) == ("business" to "company"))
        assertTrue(SearchIndexBuild.poiCategory(mapOf("craft" to "plumber")) == ("business" to "plumber"))
        assertTrue(SearchIndexBuild.poiCategory(mapOf("amenity" to "university")) == ("education" to "university"))
        assertTrue(SearchIndexBuild.poiCategory(mapOf("amenity" to "townhall")) == ("public" to "townhall"))
    }
}
