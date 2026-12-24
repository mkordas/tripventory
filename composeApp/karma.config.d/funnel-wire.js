// Test-only local HTTP fixture for the actual Wasm Ktor transport. Never loaded
// by the production distribution or connected to an application backend.
function funnelWireFixture() {
    let redirected = 0;
    let cleanPosts = 0;
    let redirectPosts = 0;
    return (req, res, next) => {
        const path = req.url.split("?")[0];
        if (!path.startsWith("/__funnel_wire/")) return next();
        res.setHeader("Cache-Control", "no-store");
        if (path === "/__funnel_wire/probe" && req.method === "GET") {
            redirected = cleanPosts = redirectPosts = 0;
            res.statusCode = (req.headers.cookie || "").includes("TV_SYNTH_WIRE_TEST=present")
                && Boolean(req.headers.referer) ? 204 : 422;
            return res.end();
        }
        if (path === "/__funnel_wire/status" && req.method === "GET") {
            res.statusCode = cleanPosts === 1 && redirectPosts === 1 && redirected === 0 ? 204 : 422;
            return res.end();
        }
        if (path === "/__funnel_wire/redirect-target") {
            redirected++;
            res.statusCode = 204;
            return res.end();
        }
        if (req.method !== "POST" ||
            !["/__funnel_wire/accept/api/v1/telemetry/funnels", "/__funnel_wire/redirect/api/v1/telemetry/funnels"].includes(path)) {
            res.statusCode = 404;
            return res.end();
        }
        let body = "";
        req.setEncoding("utf8");
        req.on("data", chunk => { body += chunk; });
        req.on("end", () => {
            const forbidden = ["cookie", "authorization", "proxy-authorization", "referer", "x-request-id"];
            const valid = !forbidden.some(header => header in req.headers)
                && /^application\/json(?:;|$)/i.test(req.headers["content-type"] || "")
                && body === '{"event":"feature_opened_explore"}';
            if (!valid) { res.statusCode = 422; return res.end(); }
            if (path.includes("/redirect/")) {
                redirectPosts++;
                res.statusCode = 307;
                res.setHeader("Location", "/__funnel_wire/redirect-target");
            } else {
                cleanPosts++;
                res.statusCode = 204;
            }
            return res.end();
        });
    };
}
// Karma's legacy node-di parser cannot infer arrow-function parameters.
// The fixture is self-contained and has no injectable dependencies.
funnelWireFixture.$inject = [];
config.plugins = (config.plugins || ["karma-*"]).concat([{ "middleware:funnel-wire": ["factory", funnelWireFixture] }]);
config.beforeMiddleware = (config.beforeMiddleware || []).concat(["funnel-wire"]);
