package fr.navgps.app.routing

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File

/**
 * Valhalla pour les tests sur ordinateur : paquet Python « pyvalhalla » (même moteur que valhalla-mobile).
 * Python : variable VALHALLA_PY, sinon ~/vh/bin/python3 (pip install pyvalhalla osmium).
 */
object PyValhalla {
    val python: File = File(System.getenv("VALHALLA_PY") ?: (System.getProperty("user.home") + "/vh/bin/python3"))
    fun available() = python.canExecute()

    private fun run(vararg args: String, dir: File? = null) {
        val p = ProcessBuilder(*args).directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "échec ${args.toList()} :\n$out" }
    }

    private val tool = """
import json, os, subprocess, sys, valhalla
from valhalla import get_config
cmd = sys.argv[1]
if cmd == "build":
    pbf, out = sys.argv[2], sys.argv[3]
    os.makedirs(os.path.join(out, "tiles"), exist_ok=True)
    cfg = get_config(tile_extract="", tile_dir=os.path.join(out, "tiles"))
    cfg["mjolnir"]["admin"] = os.path.join(out, "admins.sqlite")
    cfg["mjolnir"]["timezone"] = ""
    path = os.path.join(out, "build.json")
    json.dump(cfg, open(path, "w"))
    b = os.path.join(os.path.dirname(valhalla.__file__), "bin")
    # Valhalla veut des données triées (nœuds, chemins, relations, chacun par identifiant)
    import osmium
    from osmium.osm import mutable
    nodes, ways, rels = {}, {}, {}
    for o in osmium.FileProcessor(pbf):
        tags = {t.k: t.v for t in o.tags}
        if o.is_node(): nodes[o.id] = mutable.Node(id=o.id, version=max(o.version, 1), location=(o.location.lon, o.location.lat), tags=tags)
        elif o.is_way(): ways[o.id] = mutable.Way(id=o.id, version=max(o.version, 1), nodes=[n.ref for n in o.nodes], tags=tags)
        elif o.is_relation(): rels[o.id] = mutable.Relation(id=o.id, version=max(o.version, 1), members=[(m.type, m.ref, m.role) for m in o.members], tags=tags)
    pbf = os.path.join(out, "sorted.osm.pbf")
    w = osmium.SimpleWriter(pbf, overwrite=True)
    for d in (nodes, ways, rels):
        for k in sorted(d): w.add(d[k])
    w.close()
    subprocess.run([os.path.join(b, "valhalla_build_admins"), "-c", path, pbf], check=True, capture_output=True)
    subprocess.run([os.path.join(b, "valhalla_build_tiles"), "-c", path, pbf], check=True, capture_output=True)
elif cmd == "topbf":
    import osmium
    w = osmium.SimpleWriter(sys.argv[3], overwrite=True)
    for o in osmium.FileProcessor(sys.argv[2]):
        w.add(o)
    w.close()
elif cmd == "serve":
    from valhalla import Actor
    cfg = json.load(open(sys.argv[2]))
    a = Actor(cfg)
    for line in sys.stdin:
        q = json.loads(line)
        try:
            r = getattr(a, q["a"])(q["j"])
            out = {"ok": r}
        except Exception as e:
            out = {"err": str(e)}
        sys.stdout.write(json.dumps(out) + "\n"); sys.stdout.flush()
"""
    private val toolFile: File by lazy { File.createTempFile("pyvalhalla", ".py").apply { writeText(tool); deleteOnExit() } }

    /** Construit les tuiles d'un .osm.pbf (ou .osm XML, converti) dans [out]/tiles ; renvoie ce dossier. */
    fun buildTiles(osm: File, out: File): File {
        out.deleteRecursively(); out.mkdirs()
        val pbf = if (osm.name.endsWith(".pbf")) osm else File(out, "input.osm.pbf").also { run(python.path, "-I", toolFile.path, "topbf", osm.path, it.path) }
        run(python.path, "-I", toolFile.path, "build", pbf.path, out.path)
        return File(out, "tiles")
    }

    /** Moteur : un processus Python qui garde Valhalla chargé. */
    class Engine(tilesDir: File) : ValhallaEngine {
        private val proc: Process
        private val w: BufferedWriter
        private val r: BufferedReader

        init {
            val cfgFile = File(tilesDir.parentFile, "test-config.json")
            // Même configuration que sur le téléphone (limites élargies)
            val base = JSONObject(File(tilesDir.parentFile, "build.json").readText())
            val phone = JSONObject(ValhallaConfigForTests.limits())
            base.put("service_limits", deepMerge(base.getJSONObject("service_limits"), phone))
            base.getJSONObject("mjolnir").put("tile_extract", "").put("traffic_extract", "")
            cfgFile.writeText(base.toString())
            proc = ProcessBuilder(python.path, "-I", toolFile.path, "serve", cfgFile.path).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
            w = proc.outputStream.bufferedWriter(); r = proc.inputStream.bufferedReader()
        }

        private fun deepMerge(a: JSONObject, b: JSONObject): JSONObject {
            for (k in b.keys()) {
                val v = b.get(k)
                if (v is JSONObject && a.optJSONObject(k) != null) deepMerge(a.getJSONObject(k), v) else a.put(k, v)
            }
            return a
        }

        @Synchronized private fun call(action: String, json: String): String {
            w.write(JSONObject().put("a", action).put("j", json).toString()); w.newLine(); w.flush()
            val o = JSONObject(r.readLine() ?: error("Valhalla (Python) arrêté"))
            if (o.has("err")) {
                val m = o.getString("err")
                val code = Regex("\"code\"\\s*:\\s*(\\d+)").find(m)?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("^(\\d+)").find(m.trim())?.groupValues?.get(1)?.toIntOrNull() ?: -1
                throw ValhallaError(code, m)
            }
            return o.getString("ok")
        }

        override fun route(json: String) = call("route", json)
        override fun traceAttributes(json: String) = call("trace_attributes", json)
        override fun matrix(json: String) = call("matrix", json)
        override fun close() { runCatching { w.close() }; proc.destroy() }
    }
}

/** Limites de service identiques à celles de l'application (ValhallaAndroid.configJson). */
object ValhallaConfigForTests {
    fun limits(): String = """
        {"auto": {"max_distance": 5000000.0, "max_locations": 50, "max_matrix_distance": 4000000.0, "max_matrix_location_pairs": 2500},
         "pedestrian": {"max_distance": 500000.0, "max_locations": 50},
         "trace": {"max_shape": 100000, "max_distance": 5000000.0},
         "max_alternates": 3, "max_exclude_polygons_length": 100000}
    """.trimIndent()
}
