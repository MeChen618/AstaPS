package emu.grasscutter.server.http;

import io.javalin.http.Handler;
import io.javalin.router.JavalinDefaultRoutingApi;

/** Defines routes for a Javalin routing API. */
public interface Router {

    /**
     * Called when the router is initialized by Express.
     *
     * @param routes The Javalin routing API.
     */
    void applyRoutes(JavalinDefaultRoutingApi routes);

    /**
     * Applies this handler to all endpoint types
     *
     * @param routes The Javalin routing API.
     * @param path
     * @param ctx
     * @return The Javalin routing API.
     */
    default JavalinDefaultRoutingApi allRoutes(
            JavalinDefaultRoutingApi routes, String path, Handler ctx) {
        routes.get(path, ctx);
        routes.post(path, ctx);
        routes.put(path, ctx);
        routes.patch(path, ctx);
        routes.delete(path, ctx);

        return routes;
    }
}
