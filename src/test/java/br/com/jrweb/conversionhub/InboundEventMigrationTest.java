package br.com.jrweb.conversionhub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Testa as migrações num Postgres de verdade (Testcontainers): a tabela existe,
 * os padrões estão certos e a idempotência da opção B funciona.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class InboundEventMigrationTest {

	// Mesmo SQL que o código de produção vai usar: a cópia soma no contador.
	private static final String UPSERT = """
			INSERT INTO inbound_event
			    (source, source_event_key, event_name, event_time, external_event_id, payload)
			VALUES (?, ?, ?, now(), ?, '{}'::jsonb)
			ON CONFLICT (source, source_event_key)
			DO UPDATE SET received_count = inbound_event.received_count + 1,
			              last_received_at = now()
			""";

	private static final String PLAIN_INSERT = """
			INSERT INTO inbound_event
			    (source, source_event_key, event_name, event_time, external_event_id, payload)
			VALUES (?, ?, ?, now(), ?, '{}'::jsonb)
			""";

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void cleanTable() {
		jdbc.update("DELETE FROM inbound_event");
	}

	@Test
	void flywayAplicouTodasAsMigracoes() {
		String version = jdbc.queryForObject(
				"SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1",
				String.class);

		assertThat(version).isEqualTo("2");
	}

	@Test
	void statusSkippedEAceito() {
		upsert("HOTMART", "HP123:PURCHASE_REFUNDED", "Refund");

		jdbc.update("UPDATE inbound_event SET status = 'SKIPPED'");

		assertThat(jdbc.queryForObject("SELECT status FROM inbound_event", String.class))
				.isEqualTo("SKIPPED");
	}

	@Test
	void eventoNovoComecaPendenteSemTentativas() {
		upsert("HOTMART", "HP123:PURCHASE_APPROVED", "Purchase");

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT status, attempts, received_count, next_attempt_at FROM inbound_event");

		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(0);
		assertThat(row.get("received_count")).isEqualTo(1);
		assertThat(row.get("next_attempt_at")).isNotNull();
	}

	@Test
	void mesmoWebhookDuasVezesGuardaUmaLinhaEContaAsDuas() {
		upsert("HOTMART", "HP123:PURCHASE_APPROVED", "Purchase");
		upsert("HOTMART", "HP123:PURCHASE_APPROVED", "Purchase");

		assertThat(countRows()).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT received_count FROM inbound_event", Integer.class))
				.isEqualTo(2);
	}

	@Test
	void mesmaCompraComOutroEventoViraOutraLinha() {
		upsert("HOTMART", "HP123:PURCHASE_APPROVED", "Purchase");
		upsert("HOTMART", "HP123:PURCHASE_REFUNDED", "Refund");

		assertThat(countRows()).isEqualTo(2);
	}

	@Test
	void mesmaChaveDeOutraOrigemViraOutraLinha() {
		upsert("HOTMART", "123:PURCHASE_APPROVED", "Purchase");
		upsert("KIWIFY", "123:PURCHASE_APPROVED", "Purchase");

		assertThat(countRows()).isEqualTo(2);
	}

	@Test
	void insertSemOnConflictNaChaveRepetidaERecusado() {
		insert("HOTMART", "HP123:PURCHASE_APPROVED");

		assertThatThrownBy(() -> insert("HOTMART", "HP123:PURCHASE_APPROVED"))
				.isInstanceOf(DuplicateKeyException.class);
	}

	@Test
	void statusForaDaListaERecusado() {
		upsert("HOTMART", "HP123:PURCHASE_APPROVED", "Purchase");

		assertThatThrownBy(() -> jdbc.update("UPDATE inbound_event SET status = 'ENVIADO'"))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	private void upsert(String source, String key, String eventName) {
		jdbc.update(UPSERT, source, key, eventName, source.toLowerCase() + ":" + key);
	}

	private void insert(String source, String key) {
		jdbc.update(PLAIN_INSERT, source, key, "Purchase", source.toLowerCase() + ":" + key);
	}

	private int countRows() {
		return jdbc.queryForObject("SELECT count(*) FROM inbound_event", Integer.class);
	}

}
