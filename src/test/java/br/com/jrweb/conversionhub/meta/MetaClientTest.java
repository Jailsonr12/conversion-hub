package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import br.com.jrweb.conversionhub.config.MetaProperties;
import br.com.jrweb.conversionhub.meta.MetaSendResult.Status;
import tools.jackson.databind.json.JsonMapper;

/** J3: o cliente HTTP contra uma Meta falsa de verdade (servidor HTTP local). */
class MetaClientTest {

	private static final String TOKEN = "TOKEN_DE_TESTE";

	private final JsonMapper mapper = JsonMapper.builder().build();

	private final MetaProperties properties = new MetaProperties("1234567890", TOKEN, "v26.0", null);

	private final AtomicReference<String> path = new AtomicReference<>();

	private final AtomicReference<String> authorization = new AtomicReference<>();

	private final AtomicReference<String> body = new AtomicReference<>();

	private HttpServer server;

	private volatile int status;

	private volatile String response;

	private volatile long delayMillis;

	@BeforeEach
	void startFakeMeta() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			path.set(exchange.getRequestURI().toString());
			authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
			body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			sleep(delayMillis);
			byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		});
		server.start();
	}

	@AfterEach
	void stopFakeMeta() {
		server.stop(0);
	}

	@Test
	void enviaParaOPixelCertoComTokenNoHeaderEOCorpoDoMapper() {
		answer(200, MetaResponseClassifierTest.OK);

		MetaSendResult result = client(Duration.ofSeconds(5)).send(Map.of("data", List.of(Map.of("event_name", "Purchase"))));

		assertThat(result).isEqualTo(new MetaSendResult(Status.OK, 1, null));
		assertThat(path.get()).isEqualTo("/v26.0/1234567890/events");
		assertThat(authorization.get()).isEqualTo("Bearer " + TOKEN);
		assertThat(body.get()).isEqualTo("{\"data\":[{\"event_name\":\"Purchase\"}]}");
	}

	@Test
	void tokenNuncaVaiNaUrl() {
		answer(200, MetaResponseClassifierTest.OK);

		client(Duration.ofSeconds(5)).send(Map.of("data", List.of()));

		assertThat(path.get()).doesNotContain(TOKEN).doesNotContain("access_token");
	}

	@Test
	void erroDoEventoVoltaClassificadoESemOToken() {
		answer(400, MetaResponseClassifierTest.MISSING_EVENT_NAME);

		MetaSendResult result = client(Duration.ofSeconds(5)).send(Map.of("data", List.of()));

		assertThat(result.status()).isEqualTo(Status.EVENT_ERROR);
		assertThat(result.error()).contains("subcode=2804019").doesNotContain(TOKEN);
	}

	@Test
	void tokenInvalidoVoltaComoCredencial() {
		answer(401, MetaResponseClassifierTest.BAD_TOKEN);

		assertThat(client(Duration.ofSeconds(5)).send(Map.of("data", List.of())).status()).isEqualTo(Status.CREDENTIAL);
	}

	@Test
	void erro500VoltaComoTransitorio() {
		answer(500, "{\"error\":{\"message\":\"x\",\"code\":1,\"is_transient\":true}}");

		assertThat(client(Duration.ofSeconds(5)).send(Map.of("data", List.of())).status()).isEqualTo(Status.TRANSIENT);
	}

	@Test
	void metaLentaDemaisEstouraOTimeoutEETransitorio() {
		answer(200, MetaResponseClassifierTest.OK);
		delayMillis = 2_000;

		MetaSendResult result = client(Duration.ofMillis(300)).send(Map.of("data", List.of()));

		assertThat(result.status()).isEqualTo(Status.TRANSIENT);
		assertThat(result.error()).startsWith("sem resposta da Meta").doesNotContain(TOKEN);
	}

	@Test
	void metaForaDoArETransitorio() throws IOException {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		MetaClient client = new MetaClient(properties, mapper, "http://127.0.0.1:" + closedPort, Duration.ofSeconds(2));

		MetaSendResult result = client.send(Map.of("data", List.of()));

		assertThat(result.status()).isEqualTo(Status.TRANSIENT);
		assertThat(result.error()).doesNotContain(TOKEN);
	}

	private MetaClient client(Duration timeout) {
		return new MetaClient(properties, mapper, "http://127.0.0.1:" + server.getAddress().getPort(), timeout);
	}

	private void answer(int status, String response) {
		this.status = status;
		this.response = response;
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

}
