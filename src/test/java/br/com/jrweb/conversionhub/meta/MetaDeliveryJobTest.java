package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;
import br.com.jrweb.conversionhub.meta.MetaDeliveryJob.RunSummary;

/**
 * J5: a tabela de aceite do plano, de ponta a ponta: Postgres real + job +
 * mapper + cliente HTTP + uma Meta falsa (servidor HTTP local).
 */
@ExtendWith(OutputCaptureExtension.class)
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MetaDeliveryJobTest {

	record Answer(int status, String body) {
	}

	static final Answer OK = new Answer(200, "{\"events_received\":1,\"fbtrace_id\":\"T\"}");

	static final Answer EVENT_ERROR = new Answer(400,
			"{\"error\":{\"message\":\"Invalid parameter\",\"code\":100,\"error_subcode\":2804019,\"is_transient\":false,\"fbtrace_id\":\"T\"}}");

	static final Answer SERVER_ERROR = new Answer(500, "{\"error\":{\"message\":\"x\",\"code\":1,\"is_transient\":true}}");

	static final Answer BAD_TOKEN = new Answer(401,
			"{\"error\":{\"message\":\"Malformed access token\",\"code\":190,\"fbtrace_id\":\"T\"}}");

	static final HttpServer META = startFakeMeta();

	/** Corpos recebidos pela Meta falsa, em ordem. */
	static final List<String> REQUESTS = new CopyOnWriteArrayList<>();

	/** Header Authorization de cada pedido, para provar que o token saiu de verdade. */
	static final List<String> AUTH_HEADERS = new CopyOnWriteArrayList<>();

	static volatile Function<String, Answer> answer = body -> OK;

	@DynamicPropertySource
	static void fakeMetaUrl(DynamicPropertyRegistry registry) {
		registry.add("hub.meta.graph-url", () -> "http://127.0.0.1:" + META.getAddress().getPort());
		registry.add("hub.meta.timeout", () -> "2s");
	}

	@AfterAll
	static void stopFakeMeta() {
		META.stop(0);
	}

	@Autowired
	private MetaDeliveryJob job;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void reset() {
		jdbc.update("DELETE FROM inbound_event");
		REQUESTS.clear();
		AUTH_HEADERS.clear();
		answer = body -> OK;
	}

	@Test
	void metaRespondeOkViraSent() {
		long id = pending("HP1", 0);

		RunSummary summary = job.runOnce();

		assertThat(summary.sent()).isEqualTo(1);
		assertThat(status(id)).isEqualTo("SENT");
		assertThat(row(id).get("sent_at")).isNotNull();
		assertThat(REQUESTS).hasSize(1);
		assertThat(REQUESTS.get(0)).contains("\"event_id\":\"hotmart:HP1:purchase\"").contains("\"em\":\"hash-do-email\"");
	}

	@Test
	void meta500FicaPendenteComUmaTentativaEVoltaEmUmMinuto() {
		answer = body -> SERVER_ERROR;
		long id = pending("HP1", 0);

		Instant before = Instant.now();
		job.runOnce();

		Map<String, Object> row = row(id);
		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(1);
		Instant next = ((Timestamp) row.get("next_attempt_at")).toInstant();
		assertThat(next).isBetween(before.plus(Duration.ofMinutes(1)), Instant.now().plus(Duration.ofMinutes(1)));
		assertThat((String) row.get("last_error")).startsWith("HTTP 500");
	}

	@Test
	void falhaTransitoriaDepoisDaQuintaRetentativaViraFailedComLogDeErro(CapturedOutput output) {
		answer = body -> SERVER_ERROR;
		long id = pending("HP1", 5);

		job.runOnce();

		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(output.getAll()).contains("hotmart:HP1:purchase (id " + id + ") virou FAILED");
	}

	@Test
	void quartaRetentativaAindaEspera() {
		answer = body -> SERVER_ERROR;
		long id = pending("HP1", 4);

		job.runOnce();

		assertThat(status(id)).isEqualTo("PENDING");
		assertThat(row(id).get("attempts")).isEqualTo(5);
	}

	@Test
	void erroDoEventoViraFailedNaHora() {
		answer = body -> EVENT_ERROR;
		long id = pending("HP1", 0);

		job.runOnce();

		assertThat(status(id)).isEqualTo("FAILED");
		assertThat((String) row(id).get("last_error")).contains("subcode=2804019");
	}

	@Test
	void umEventoRuimNoLoteNaoDerrubaOsOutros() {
		// A Meta recusa o lote inteiro se um evento for ruim; sozinho, só o ruim falha.
		answer = body -> body.contains("RUIM") ? EVENT_ERROR : OK;
		long good1 = pending("HP1", 0);
		long bad = pending("RUIM", 0);
		long good2 = pending("HP2", 0);

		RunSummary summary = job.runOnce();

		assertThat(status(good1)).isEqualTo("SENT");
		assertThat(status(good2)).isEqualTo("SENT");
		assertThat(status(bad)).isEqualTo("FAILED");
		assertThat(summary.sent()).isEqualTo(2);
		assertThat(summary.failed()).isEqualTo(1);
		assertThat(REQUESTS).hasSize(4); // o lote + os 3 sozinhos
	}

	@Test
	void tokenInvalidoNaoGastaTentativaEFicaPendente(CapturedOutput output) {
		answer = body -> BAD_TOKEN;
		long id = pending("HP1", 0);

		RunSummary summary = job.runOnce();

		assertThat(summary.credentialError()).isTrue();
		Map<String, Object> row = row(id);
		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(0);
		assertThat(output.getAll()).contains("a Meta recusou o token ou a permissão");
	}

	@Test
	void pendenteComMaisDeSeisDiasExpiraSemChamarAMeta() {
		long id = insert("VELHO", "PENDING", 0, Instant.now().minus(Duration.ofDays(6).plusHours(1)));

		RunSummary summary = job.runOnce();

		assertThat(status(id)).isEqualTo("EXPIRED");
		assertThat(summary.expired()).isEqualTo(1);
		assertThat(REQUESTS).isEmpty();
	}

	@Test
	void failedComMaisDeSeisDiasExpira() {
		long id = insert("F_VELHO", "FAILED", 5, Instant.now().minus(Duration.ofDays(6).plusHours(1)));

		job.runOnce();

		assertThat(status(id)).isEqualTo("EXPIRED");
	}

	@Test
	void runbookDeReenvioFazOFailedVirarSent() throws IOException {
		// J6.5: roda o SQL do próprio runbook, como a pessoa de plantão faria.
		answer = body -> EVENT_ERROR;
		long id = pending("HP1", 0);
		long old = insert("F_VELHO", "FAILED", 5, Instant.now().minus(Duration.ofDays(6).plusHours(1)));
		job.runOnce();
		assertThat(status(id)).isEqualTo("FAILED");

		// Passo 2 acha a venda; passo 6 a devolve para a fila (a velha fica de fora).
		assertThat(jdbc.queryForList(runbookStep("passo 2: listar"))).extracting(r -> r.get("id")).contains(id);
		jdbc.update("UPDATE inbound_event SET status = 'FAILED', next_attempt_at = NULL WHERE id = ?", old);
		int requeued = jdbc.update(runbookStep("passo 6: reenviar"));
		assertThat(requeued).isEqualTo(1);

		answer = body -> OK; // causa corrigida (passo 4)
		job.runOnce();

		assertThat(status(id)).isEqualTo("SENT");
		assertThat(row(id).get("last_error")).isNull();
		assertThat(jdbc.queryForList(runbookStep("passo 7: conferir"))).isNotEmpty();
	}

	/** O bloco ```sql do runbook que começa com "-- {step}". */
	private static String runbookStep(String step) throws IOException {
		String runbook = Files.readString(Path.of("docs/runbook-reenvio.md"));
		Matcher m = Pattern.compile("```sql\n-- " + Pattern.quote(step) + "\n(.*?)```", Pattern.DOTALL)
				.matcher(runbook);
		assertThat(m.find()).as("runbook sem o bloco \"%s\"", step).isTrue();
		return m.group(1);
	}

	@Test
	void semNadaPendenteNaoChamaAMeta() {
		RunSummary summary = job.runOnce();

		assertThat(summary.total()).isZero();
		assertThat(REQUESTS).isEmpty();
	}

	@Test
	void backoffSegueOE4() {
		assertThat(MetaDeliveryJob.BACKOFF).containsExactly(Duration.ofMinutes(1), Duration.ofMinutes(5),
				Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12));
		assertThat(MetaDeliveryJob.backoff(0)).isEqualTo(Duration.ofMinutes(1));
		assertThat(MetaDeliveryJob.backoff(4)).isEqualTo(Duration.ofHours(12));
	}

	/**
	 * J6: passa por todos os caminhos do job (SENT, retry, FAILED por esgotar,
	 * FAILED por erro do evento, lote dividido, credencial, EXPIRED) e confere
	 * que o log não tem token, hash nem payload. Como o T7, para o envio.
	 */
	@Test
	void nenhumCaminhoDoJobLogaTokenHashOuPayload(CapturedOutput output) {
		String hash = "f1e2d3c4b5a6f1e2d3c4b5a6f1e2d3c4b5a6f1e2d3c4b5a6f1e2d3c4b5a6f1e2";
		String payload = "{\"source\":{},\"user_data\":{\"em\":\"" + hash + "\",\"ph\":\"" + hash
				+ "\"},\"custom_data\":{\"value\":1500,\"currency\":\"BRL\"}}";

		// Rodada 1: OK, 500 (retry), 500 na última tentativa (FAILED) e um ruim no lote (E12).
		answer = body -> body.contains("RUIM") ? EVENT_ERROR : body.contains("CAI") ? SERVER_ERROR : OK;
		insert("OK1", "PENDING", 0, Instant.now().minus(Duration.ofHours(1)), payload);
		insert("CAI_RETRY", "PENDING", 0, Instant.now().minus(Duration.ofHours(1)), payload);
		insert("CAI_FIM", "PENDING", 5, Instant.now().minus(Duration.ofHours(1)), payload);
		insert("RUIM", "PENDING", 0, Instant.now().minus(Duration.ofHours(1)), payload);
		insert("VELHO", "PENDING", 0, Instant.now().minus(Duration.ofDays(7)), payload);
		RunSummary first = job.runOnce();

		// Rodada 2: token recusado.
		answer = body -> BAD_TOKEN;
		insert("TOKEN", "PENDING", 0, Instant.now().minus(Duration.ofHours(1)), payload);
		RunSummary second = job.runOnce();

		// Os caminhos aconteceram mesmo...
		assertThat(first).isEqualTo(new RunSummary(1, 1, 2, 1, false));
		assertThat(second.credentialError()).isTrue();
		assertThat(AUTH_HEADERS).isNotEmpty().allMatch("Bearer TOKEN_DE_TESTE"::equals);
		assertThat(REQUESTS).anyMatch(body -> body.contains(hash));
		String log = output.getAll();
		assertThat(log)
				.contains("viraram EXPIRED")
				.contains("hotmart:CAI_FIM:purchase")
				.contains("hotmart:RUIM:purchase")
				.contains("recusou o token")
				.contains("enviados=1, retry=1, failed=2, expirados=1");
		// ...e nenhum deles levou segredo, hash ou pedaço do corpo enviado.
		for (String forbidden : List.of("TOKEN_DE_TESTE", "Bearer", hash, "user_data", "custom_data",
				"\"em\"", "\"data\"")) {
			assertThat(log).as("o log não pode conter \"%s\"", forbidden).doesNotContain(forbidden);
		}
	}

	private long pending(String key, int attempts) {
		return insert(key, "PENDING", attempts, Instant.now().minus(Duration.ofHours(1)));
	}

	private long insert(String key, String status, int attempts, Instant eventTime) {
		return insert(key, status, attempts, eventTime,
				"{\"source\":{},\"user_data\":{\"em\":\"hash-do-email\"},\"custom_data\":{\"value\":1500,\"currency\":\"BRL\"}}");
	}

	private long insert(String key, String status, int attempts, Instant eventTime, String payload) {
		return jdbc.queryForObject("""
				INSERT INTO inbound_event
				    (source, source_event_key, event_name, event_time, external_event_id, payload, status,
				     attempts, next_attempt_at)
				VALUES ('HOTMART', ?, 'Purchase', ?, ?, ?::jsonb, ?, ?, now() - interval '1 minute')
				RETURNING id
				""", Long.class, key + ":PURCHASE_APPROVED", Timestamp.from(eventTime), "hotmart:" + key + ":purchase",
				payload, status, attempts);
	}

	private String status(long id) {
		return jdbc.queryForObject("SELECT status FROM inbound_event WHERE id = ?", String.class, id);
	}

	private Map<String, Object> row(long id) {
		return jdbc.queryForMap(
				"SELECT status, attempts, next_attempt_at, last_error, sent_at FROM inbound_event WHERE id = ?", id);
	}

	private static HttpServer startFakeMeta() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				REQUESTS.add(body);
				AUTH_HEADERS.add(exchange.getRequestHeaders().getFirst("Authorization"));
				Answer a = answer.apply(body);
				byte[] bytes = a.body().getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(a.status(), bytes.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(bytes);
				}
			});
			server.start();
			return server;
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

}
