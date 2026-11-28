package br.com.jrweb.conversionhub.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;

/** T5: o upsert grava, conta as cópias e nunca grava dado pessoal aberto. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class InboundEventRepositoryTest {

	private static final String HASH_EMAIL = "8ff54eeab415dc1a98c472d605195268015352a8b462ab174fe2525b1460e9d6";

	@Autowired
	private InboundEventRepository repository;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void cleanTable() {
		jdbc.update("DELETE FROM inbound_event");
	}

	@Test
	void eventoParaAMetaFicaPendente() {
		UpsertResultCheck result = save(purchase("HP1"));

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT source, source_event_key, event_name, external_event_id, status, attempts, next_attempt_at, event_time"
						+ " FROM inbound_event WHERE id = ?", result.id);

		assertThat(result.duplicate).isFalse();
		assertThat(row.get("source")).isEqualTo("HOTMART");
		assertThat(row.get("source_event_key")).isEqualTo("HP1:PURCHASE_APPROVED");
		assertThat(row.get("event_name")).isEqualTo("Purchase");
		assertThat(row.get("external_event_id")).isEqualTo("hotmart:HP1:purchase");
		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(0);
		assertThat(row.get("next_attempt_at")).isNotNull();
		assertThat(((java.sql.Timestamp) row.get("event_time")).toInstant())
				.isEqualTo(Instant.ofEpochSecond(1511783346L));
	}

	@Test
	void mesmoEventoDuasVezesGuardaUmaLinhaComContador2() {
		UpsertResultCheck first = save(purchase("HP1"));
		UpsertResultCheck second = save(purchase("HP1"));

		assertThat(second.id).isEqualTo(first.id);
		assertThat(second.duplicate).isTrue();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM inbound_event", Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT received_count FROM inbound_event", Integer.class)).isEqualTo(2);
	}

	@Test
	void eventoQueNaoVaiParaAMetaFicaSkippedSemProximaTentativa() {
		CanonicalEvent refund = new CanonicalEvent("HOTMART", "HP1:PURCHASE_REFUNDED", "PURCHASE_REFUNDED",
				Instant.ofEpochSecond(1511783346L), "hotmart:HP1:PURCHASE_REFUNDED", false, null, null, null,
				Map.of("event", "PURCHASE_REFUNDED"));

		UpsertResultCheck result = save(refund);

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT status, next_attempt_at FROM inbound_event WHERE id = ?", result.id);
		assertThat(row.get("status")).isEqualTo("SKIPPED");
		assertThat(row.get("next_attempt_at")).isNull();
	}

	@Test
	void payloadTemOrigemHashEValorMasNaoODadoAberto() {
		UpsertResultCheck result = save(purchase("HP1"));

		String payload = jdbc.queryForObject("SELECT payload::text FROM inbound_event WHERE id = ?", String.class,
				result.id);

		assertThat(payload)
				.contains("\"user_data\"")
				.contains(HASH_EMAIL)
				.contains("\"custom_data\"")
				.contains("1500")
				.contains("BRL")
				.contains("\"transaction\": \"HP1\"")
				.doesNotContain("maria@gmail.com")
				.doesNotContain("51999998888");
	}

	@Test
	void consultaDeEventosPendentesUsaOPayload() {
		save(purchase("HP1"));

		String hash = jdbc.queryForObject(
				"SELECT payload->'user_data'->>'em' FROM inbound_event WHERE status = 'PENDING'", String.class);

		assertThat(hash).isEqualTo(HASH_EMAIL);
	}

	private UpsertResultCheck save(CanonicalEvent event) {
		Map<String, String> hashed = event.userData() == null ? Map.of() : Map.of("em", HASH_EMAIL);
		InboundEventRepository.UpsertResult result = repository.upsert(event, hashed);
		return new UpsertResultCheck(result.id(), result.duplicate());
	}

	private static CanonicalEvent purchase(String transaction) {
		UserData buyer = new UserData("maria@gmail.com", "51999998888", "Maria", "Silva", null, null, null, null);
		return new CanonicalEvent("HOTMART", transaction + ":PURCHASE_APPROVED", "Purchase",
				Instant.ofEpochSecond(1511783346L), "hotmart:" + transaction + ":purchase", true, buyer,
				new BigDecimal("1500"), "BRL",
				Map.of("event", "PURCHASE_APPROVED", "purchase", Map.of("transaction", transaction)));
	}

	private record UpsertResultCheck(long id, boolean duplicate) {
	}

}
