package br.com.jrweb.conversionhub.event;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Grava o evento na {@code inbound_event} com idempotência: a mesma chave
 * não vira linha nova, só soma em {@code received_count} (opção B).
 *
 * <p>O que vai para o banco: o payload já sem dado pessoal (D4), os dados
 * do comprador <b>só com hash</b> e o valor. O {@link UserData} aberto do
 * {@link CanonicalEvent} nunca é gravado.
 */
@Repository
public class InboundEventRepository {

	// A cópia não muda nada do evento original: só conta e marca a hora.
	private static final String UPSERT = """
			INSERT INTO inbound_event
			    (source, source_event_key, event_name, event_time, external_event_id,
			     payload, status, next_attempt_at)
			VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?)
			ON CONFLICT (source, source_event_key)
			DO UPDATE SET received_count = inbound_event.received_count + 1,
			              last_received_at = now()
			RETURNING id, received_count
			""";

	private final JdbcTemplate jdbc;

	private final JsonMapper mapper;

	public InboundEventRepository(JdbcTemplate jdbc, JsonMapper mapper) {
		this.jdbc = jdbc;
		this.mapper = mapper;
	}

	/**
	 * @param event           evento padrão vindo do adaptador
	 * @param hashedUserData  dados do comprador já normalizados e com hash
	 *                        ({@code UserDataHasher}); vazio se não houver
	 */
	public UpsertResult upsert(CanonicalEvent event, Map<String, String> hashedUserData) {
		String status = event.sendToMeta() ? "PENDING" : "SKIPPED";
		// SKIPPED nunca é tentado: sem data de próxima tentativa.
		Timestamp nextAttemptAt = event.sendToMeta() ? new Timestamp(System.currentTimeMillis()) : null;

		return jdbc.queryForObject(UPSERT,
				(rs, row) -> new UpsertResult(rs.getLong("id"), rs.getInt("received_count")),
				event.source(),
				event.sourceEventKey(),
				event.eventName(),
				Timestamp.from(event.eventTime()),
				event.externalEventId(),
				payloadJson(event, hashedUserData),
				status,
				nextAttemptAt);
	}

	private String payloadJson(CanonicalEvent event, Map<String, String> hashedUserData) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("source", event.sanitizedPayload());
		payload.put("user_data", hashedUserData == null ? Map.of() : hashedUserData);
		Map<String, Object> customData = new LinkedHashMap<>();
		customData.put("value", event.value());
		customData.put("currency", event.currency());
		payload.put("custom_data", customData);
		return mapper.writeValueAsString(payload);
	}

	/**
	 * @param id            id da linha
	 * @param receivedCount quantas vezes esse evento chegou
	 */
	public record UpsertResult(long id, int receivedCount) {

		/** {@code true} quando a plataforma reenviou um evento que já estava gravado. */
		public boolean duplicate() {
			return receivedCount > 1;
		}

	}

}
