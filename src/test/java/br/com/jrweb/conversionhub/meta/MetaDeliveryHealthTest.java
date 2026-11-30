package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;

/** J6.5 (E11): health DOWN com FAILED ou PENDING atrasado; de fora, só UP/DOWN. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class MetaDeliveryHealthTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private MetaDeliveryHealthIndicator indicator;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void reset() {
		jdbc.update("DELETE FROM inbound_event");
	}

	@Test
	void bancoVazioFicaUp() throws Exception {
		mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
	}

	@Test
	void umFailedDerrubaParaDownSemMostrarDetalhe() throws Exception {
		insert("F1", "FAILED", null);

		// 503 + só o status (e os nomes dos grupos de probe, que não dizem nada):
		// nada de componente, contagem, chave ou erro para quem é de fora.
		String body = mvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable())
				.andExpect(jsonPath("$.status").value("DOWN"))
				.andExpect(jsonPath("$.components").doesNotExist())
				.andExpect(jsonPath("$.details").doesNotExist())
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain("F1").doesNotContain("failed").doesNotContain("Invalid");
	}

	@Test
	void pendenteAtrasadoMaisDeUmaHoraFicaDown() {
		insert("P1", "PENDING", Instant.now().minus(Duration.ofMinutes(61)));

		assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
	}

	@Test
	void pendenteAtrasadoMenosDeUmaHoraAindaEstaUp() {
		// Dentro do backoff normal: o job só não rodou ainda.
		insert("P1", "PENDING", Instant.now().minus(Duration.ofMinutes(59)));
		insert("P2", "PENDING", Instant.now().plus(Duration.ofHours(2)));

		assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
	}

	@Test
	void sentSkippedEExpiredNaoDerrubam() {
		insert("S1", "SENT", null);
		insert("K1", "SKIPPED", null);
		insert("E1", "EXPIRED", null);

		assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
	}

	@Test
	void detalheInternoTemAsContagens() {
		insert("F1", "FAILED", null);
		insert("F2", "FAILED", null);
		insert("P1", "PENDING", Instant.now().minus(Duration.ofHours(3)));

		Health health = indicator.health();

		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
		assertThat(health.getDetails()).containsEntry("failed", 2).containsEntry("pendingOverdue", 1);
	}

	private void insert(String key, String status, Instant nextAttemptAt) {
		jdbc.update("""
				INSERT INTO inbound_event
				    (source, source_event_key, event_name, event_time, external_event_id, payload, status,
				     next_attempt_at, last_error)
				VALUES ('HOTMART', ?, 'Purchase', now() - interval '1 hour', ?, '{}'::jsonb, ?, ?, ?)
				""", key + ":PURCHASE_APPROVED", "hotmart:" + key + ":purchase", status,
				nextAttemptAt == null ? null : Timestamp.from(nextAttemptAt),
				"FAILED".equals(status) ? "HTTP 400 code=100: Invalid parameter" : null);
	}

}
