package br.com.jrweb.conversionhub;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * T1: o hottok não pode vazar pelo Actuator. O /actuator/env não fica
 * exposto na web; só o /actuator/health.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ActuatorExposureTest {

	private final HttpClient http = HttpClient.newHttpClient();

	@LocalServerPort
	private int port;

	@Test
	void envNaoEstaExposto() throws Exception {
		HttpResponse<String> response = get("/actuator/env");

		assertThat(response.statusCode()).isEqualTo(404);
		assertThat(response.body()).doesNotContain("HOTTOK_DE_TESTE");
	}

	@Test
	void envDaPropriedadeNaoEstaExposto() throws Exception {
		HttpResponse<String> response = get("/actuator/env/hub.hotmart.hottok");

		assertThat(response.statusCode()).isEqualTo(404);
		assertThat(response.body()).doesNotContain("HOTTOK_DE_TESTE");
	}

	@Test
	void healthContinuaNoAr() throws Exception {
		assertThat(get("/actuator/health").statusCode()).isEqualTo(200);
	}

	private HttpResponse<String> get(String path) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
		return http.send(request, HttpResponse.BodyHandlers.ofString());
	}

}
