package br.com.jrweb.conversionhub.event;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.JdbcUpdateAffectedIncorrectNumberOfRowsException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * J4: o lado do envio da {@code inbound_event}. O lado da entrada é o
 * {@link InboundEventRepository}.
 *
 * <p>Ciclo de uma linha: {@code PENDING} → {@code SENT}, ou
 * {@code PENDING} → (retry) → {@code FAILED} → investigar → {@code PENDING} (E9, E10),
 * e qualquer {@code PENDING}/{@code FAILED} velho demais → {@code EXPIRED} (E3).
 */
@Repository
public class DeliveryRepository {

	/** O {@code last_error} guarda no máximo isso (o resumo do J3 já vem curto). */
	static final int MAX_ERROR_LENGTH = 500;

	// SKIP LOCKED: o que outra instância já pegou fica de fora (E7).
	// O filtro de idade garante que nada velho demais chega à Meta (E3).
	private static final String CLAIM_DUE = """
			SELECT id, attempts, event_name, event_time, external_event_id, payload::text AS payload
			FROM inbound_event
			WHERE status = 'PENDING'
			  AND next_attempt_at <= now()
			  AND event_time > ?
			ORDER BY next_attempt_at, id
			LIMIT ?
			FOR UPDATE SKIP LOCKED
			""";

	private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {
	};

	private final JdbcTemplate jdbc;

	private final JsonMapper mapper;

	public DeliveryRepository(JdbcTemplate jdbc, JsonMapper mapper) {
		this.jdbc = jdbc;
		this.mapper = mapper;
	}

	/**
	 * Pega até {@code limit} eventos prontos para envio e os <b>trava</b> até o
	 * fim da transação. Por isso exige uma transação aberta: sem ela, a trava
	 * sumiria na hora e duas instâncias mandariam a mesma venda.
	 *
	 * @param maxAge idade máxima do {@code event_time} (E3: 6 dias)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<ClaimedEvent> claimDue(int limit, Duration maxAge) {
		return jdbc.query(CLAIM_DUE, (rs, row) -> new ClaimedEvent(
				rs.getLong("id"),
				rs.getInt("attempts"),
				rs.getString("event_name"),
				rs.getTimestamp("event_time").toInstant(),
				rs.getString("external_event_id"),
				mapper.readValue(rs.getString("payload"), PAYLOAD)),
				cutoff(maxAge), limit);
	}

	public void markSent(long id) {
		update("""
				UPDATE inbound_event
				SET status = 'SENT', attempts = attempts + 1, sent_at = now(),
				    next_attempt_at = NULL, last_error = NULL
				WHERE id = ? AND status = 'PENDING'
				""", id);
	}

	/** Falha transitória: continua {@code PENDING}, com nova data de tentativa (E4). */
	public void markRetry(long id, Instant nextAttemptAt, String error) {
		update("""
				UPDATE inbound_event
				SET attempts = attempts + 1, next_attempt_at = ?, last_error = ?
				WHERE id = ? AND status = 'PENDING'
				""", Timestamp.from(nextAttemptAt), truncate(error), id);
	}

	/** Precisa de investigação (E9): sai da fila até alguém reenviar. */
	public void markFailed(long id, String error) {
		update("""
				UPDATE inbound_event
				SET status = 'FAILED', attempts = attempts + 1, next_attempt_at = NULL, last_error = ?
				WHERE id = ? AND status = 'PENDING'
				""", truncate(error), id);
	}

	/**
	 * E3 + E10: {@code PENDING} ou {@code FAILED} com {@code event_time} mais
	 * velho que {@code maxAge} não pode mais ir à Meta.
	 *
	 * @return quantas linhas expiraram
	 */
	public int expireOverdue(Duration maxAge) {
		return jdbc.update("""
				UPDATE inbound_event
				SET status = 'EXPIRED', next_attempt_at = NULL
				WHERE status IN ('PENDING', 'FAILED') AND event_time <= ?
				""", cutoff(maxAge));
	}

	/**
	 * E10, usado pelo runbook depois de corrigida a causa: {@code FAILED}
	 * dentro do prazo volta para a fila, com as tentativas zeradas. O
	 * {@code last_error} fica, como histórico da investigação.
	 *
	 * @return quantas linhas voltaram
	 */
	public int requeueFailed(Duration maxAge) {
		return jdbc.update("""
				UPDATE inbound_event
				SET status = 'PENDING', attempts = 0, next_attempt_at = now()
				WHERE status = 'FAILED' AND event_time > ?
				""", cutoff(maxAge));
	}

	private void update(String sql, Object... args) {
		int rows = jdbc.update(sql, args);
		if (rows != 1) {
			// Só acontece se a linha não estava PENDING: erro de lógica no job.
			throw new JdbcUpdateAffectedIncorrectNumberOfRowsException(sql, 1, rows);
		}
	}

	private static Timestamp cutoff(Duration maxAge) {
		return Timestamp.from(Instant.now().minus(maxAge));
	}

	static String truncate(String error) {
		if (error == null) {
			return null;
		}
		return error.substring(0, Math.min(error.length(), MAX_ERROR_LENGTH));
	}

}
