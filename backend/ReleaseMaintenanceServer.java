import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class ReleaseMaintenanceServer {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(
            System.getenv().getOrDefault("PORT", "8080")
        );

        HttpServer server = HttpServer.create(
            new InetSocketAddress("0.0.0.0", port), 16
        );

        server.createContext("/", exchange -> {
            try {
                boolean health =
                    "GET".equals(exchange.getRequestMethod())
                    && "/api/v1/health".equals(
                        exchange.getRequestURI().getRawPath()
                    );

                String body = health
                    ? "{\"status\":\"MAINTENANCE\",\"release\":\"milestone-7\"}"
                    : "{\"error\":\"SERVICE_UNAVAILABLE\"}";

                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

                exchange.getResponseHeaders().set(
                    "Content-Type", "application/json"
                );
                exchange.getResponseHeaders().set(
                    "Cache-Control", "no-store"
                );

                exchange.sendResponseHeaders(
                    health ? 200 : 503, bytes.length
                );

                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });

        server.start();
        System.out.println(
            "TraceMind Milestone 7 maintenance server started"
        );
    }
}
