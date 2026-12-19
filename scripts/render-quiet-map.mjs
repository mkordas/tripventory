import { mkdir, readFile } from "node:fs/promises";
import { createServer } from "node:http";
import { createRequire } from "node:module";
import { join } from "node:path";
import { once } from "node:events";

const [tools, output] = process.argv.slice(2);
if (!tools || !output) throw new Error("Usage: node scripts/render-quiet-map.mjs <tools-dir> <output-dir>");
const { chromium } = createRequire(join(tools, "package.json"))("playwright");
const dist = join(tools, "node_modules/maplibre-gl/dist");
const style = JSON.parse(await readFile(
  "composeApp/src/commonMain/composeResources/files/map/tripventory-quiet-dark.style.json", "utf8",
));
const palette = await readFile(
  "composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/MapNodeLayer.kt", "utf8",
);
function darkColor(name) {
  const match = new RegExp(name + " = Color\\(0xFF([0-9A-Fa-f]{6})\\)").exec(palette);
  if (!match) throw new Error("Missing dark map palette color: " + name);
  return "#" + match[1];
}
const track = darkColor("clusterTrack");
const fill = darkColor("clusterFill");
const html = `<!doctype html><meta charset="utf-8"><title>Quiet vector map evidence</title>
<link rel="stylesheet" href="/map.css"><script src="/map.js"></script>
<style>
html,body,#map{height:100%;margin:0}#sample {
position:absolute;left:55%;top:53%;width:32px;height:32px;
border:3px solid ${track};border-radius:100%;background:${fill};
display:grid;place-items:center;color:white;font:600 13px system-ui;pointer-events:none}
#label{position:absolute;top:8px;left:8px;padding:5px 8px;background:#111b;color:white;font:13px system-ui}
</style><main id="map"></main><div id="sample" aria-hidden="true">7</div><div id="label"></div>`;
const files = {
  "/": ["text/html; charset=utf-8", html],
  "/map.js": ["text/javascript", await readFile(join(dist, "maplibre-gl.js"))],
  "/map.css": ["text/css", await readFile(join(dist, "maplibre-gl.css"))],
};
const server = createServer((req, res) => {
  const file = files[req.url];
  if (!file) return res.writeHead(404).end();
  res.writeHead(200, { "Content-Type": file[0] }).end(file[1]);
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
const url = "http://127.0.0.1:" + server.address().port;
const warsawLabels = { en: "Warsaw", pl: "Warszawa", de: "Warschau", es: "Varsovia",
  fr: "Varsovie", it: "Varsavia", pt: "Varsóvia" };
const cities = { warsaw: [21.0122, 52.2297], paris: [2.3522, 48.8566], rome: [12.4964, 41.9028],
  barcelona: [2.1734, 41.3851], lisbon: [-9.1393, 38.7223] };
await mkdir(output, { recursive: true });
let browser;
try {
  browser = await chromium.launch({ args: ["--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
  const page = await browser.newPage({ viewport: { width: 1120, height: 760 } });
  for (const [city, center] of Object.entries(cities)) {
    const views = [4, 8, 12, 16].map(zoom => ({ zoom, phone: false }));
    if (city === "barcelona") views.push({ zoom: 12, phone: true });
    if (city === "warsaw") {
      for (const [locale, expectedLabel] of Object.entries(warsawLabels)) {
        views.push({ zoom: 12, phone: true, locale, expectedLabel });
      }
    }
    for (const { zoom, phone, locale = "en", expectedLabel } of views) {
      await page.setViewportSize(phone ? { width: 390, height: 844 } : { width: 1120, height: 760 });
      await page.goto(url);
      const features = await page.evaluate(({ style, city, center, zoom, locale, expectedLabel }) =>
        new Promise((resolve, reject) => {
          document.querySelector("#label").textContent = city + " • z" + zoom + " • " + locale + " • sample ring";
          // Keep the shipped default style untouched for English; use the same
          // metadata contract that an eventual in-app renderer will consume.
          const languageGroups = style.metadata["tripventory:language-layers"];
          const activeLabels = new Set(languageGroups[locale]);
          if (locale !== "en") {
            for (const layer of style.layers) {
              if (layer.type === "symbol") {
                layer.layout.visibility = activeLabels.has(layer.id) ? "visible" : "none";
              }
            }
          }
          const map = new maplibregl.Map({ container: "map", style, center, zoom,
            attributionControl: { compact: false }, interactive: false, fadeDuration: 0 });
          const timer = setTimeout(() => reject(new Error("Vector tiles did not settle: " + city + " z" + zoom)), 30_000);
          map.on("error", event => { clearTimeout(timer); reject(event.error ?? new Error("MapLibre error")); });
          map.on("idle", () => {
            if (!map.isStyleLoaded() || !map.areTilesLoaded()) return;
            const data = map.queryRenderedFeatures().filter(feature => feature.layer.type !== "background");
            if (data.length === 0) return;
            clearTimeout(timer);
            if (data.some(feature => feature.layer.type === "symbol" && !activeLabels.has(feature.layer.id))) {
              reject(new Error("Unexpected active language layer in " + locale));
              return;
            }
            if (expectedLabel && !data.some(feature =>
              feature.layer.id === "place-city-major-" + locale &&
              feature.properties.name === "Warszawa" &&
              feature.properties["name:" + locale] === expectedLabel)) {
              reject(new Error("Missing rendered local name " + expectedLabel + " in " + locale));
              return;
            }
            resolve(data.length);
          });
        }), { style, city, center, zoom, locale, expectedLabel });
      await page.locator('.maplibregl-ctrl-attrib a[href*="openstreetmap.org"]').first().waitFor({ state: "visible" });
      await page.locator('.maplibregl-ctrl-attrib a[href*="openfreemap.org"]').first().waitFor({ state: "visible" });
      // Attribution must be fully on the screen, including with a narrow viewport.
      const attribution = await page.locator(".maplibregl-ctrl-attrib-inner").boundingBox();
      const bounds = page.viewportSize();
      if (!attribution || attribution.x < -1 || attribution.y < -1 ||
          attribution.x + attribution.width > bounds.width + 1 ||
          attribution.y + attribution.height > bounds.height + 1) {
        throw new Error("Clipped attribution: " + city + " z" + zoom + (phone ? " phone" : ""));
      }
      await page.screenshot({ path: join(output, city + "-z" + zoom + (phone ? "-phone" : "") + (locale !== "en" ? "-" + locale : "") + ".png") });
      console.log(city + " z" + zoom + " " + locale + " rendered " + features + " vector features" +
        (expectedLabel ? "; verified label " + expectedLabel : ""));
    }
  }
} finally {
  await browser?.close();
  await new Promise(resolve => server.close(resolve));
}
