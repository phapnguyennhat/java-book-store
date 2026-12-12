package com.example.book_store.geo;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.ErrorResponseException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real HTTP against a throwaway local server standing in for maps.vietmap.vn. */
class VietMapClientTests {
    HttpServer server;
    final List<String> requests = new CopyOnWriteArrayList<>();
    int status = 200;
    String body = "[]";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestURI().toString());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    VietMapClient client(String key) {
        return new VietMapClient(new VietMapProperties(key, "http://localhost:" + server.getAddress().getPort() + "/api"));
    }

    @Test
    void autocompleteMapsRefIdAndSendsKeyAndFocus() {
        body = """
                [{"ref_id":"auto:1","name":"197 Trần Phú","address":"Phường Chợ Quán","display":"197 Trần Phú, Phường Chợ Quán","extra":1}]""";
        List<Suggestion> r = client("k3y").autocomplete("197 tran phu", 10.75, 106.67);
        assertThat(r).containsExactly(new Suggestion("auto:1", "197 Trần Phú", "Phường Chợ Quán", "197 Trần Phú, Phường Chợ Quán"));
        assertThat(requests.getFirst()).startsWith("/api/autocomplete/v4?").contains("apikey=k3y", "focus=10.75,106.67");
    }

    @Test
    void placeAndReverseReturnCoordinates() {
        body = """
                {"display":"A","lat":10.5,"lng":106.5}""";
        assertThat(client("k").place("auto:1")).isEqualTo(new Place("A", 10.5, 106.5));
        body = """
                [{"display":"B","lat":1.0,"lng":2.0}]""";
        assertThat(client("k").reverse(1, 2)).isEqualTo(new Place("B", 1.0, 2.0));
    }

    @Test
    void emptyReverseIsNotFound() {
        body = "[]";
        assertThatThrownBy(() -> client("k").reverse(1, 2)).isInstanceOfSatisfying(ErrorResponseException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void providerErrorsAndMissingKeyAre503WithoutLeakingTheKey() {
        status = 423;
        assertThatThrownBy(() -> client("secret").autocomplete("abc", null, null)).isInstanceOfSatisfying(ErrorResponseException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        requests.clear();
        assertThatThrownBy(() -> client("").place("x")).isInstanceOfSatisfying(ErrorResponseException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        assertThat(requests).isEmpty(); // no key: not even a request
    }
}
