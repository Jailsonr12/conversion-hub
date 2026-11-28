package br.com.jrweb.conversionhub.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.JdbcUpdateAffectedIncorrectNumberOfRowsException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;

/** J4: a tabela de aceite do plano, num Postgres real. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DeliveryRepositoryTest {

	private static final Duration SIX_DAYS = Duration.ofDays(6);

	@Autowired
	private DeliveryRepository repository;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate tx;

	@BeforeEach
	void cleanTable() {
		jdbc.update("DELETE FROM inbound_event");
	}

	@Test
	void pegaOPendenteVencidoComOPayloadLido() {
		long id = insert("HP1", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));

		List<ClaimedEvent> claimed = claim(10);

		assertThat(claimed).hasSize(1);
		ClaimedEvent event = claimed.get(0);
		assertThat(event.id()).isEqualTo(id);
		assertThat(event.attempts()).isZero();
		assertThat(event.eventName()).isEqualTo("Purchase");
		assertThat(event.externalEventId()).isEqualTo("hotmart:HP1:purchase");
		assertThat(event.payload()).containsKey("user_data");
		assertThat(event.payload().get("user_data")).isEqualTo(Map.of("em", "hash-do-email"));
	}

	@Test
	void naoPegaSkippedSentFailedExpiredNemQuemAindaNaoVenceu() {
		insert("SKIP", "SKIPPED", ago(Duration.ofHours(1)), null);
		insert("SENT", "SENT", ago(Duration.ofHours(1)), null);
		insert("FAIL", "FAILED", ago(Duration.ofHours(1)), null);
		insert("EXP", "EXPIRED", ago(Duration.ofHours(1)), null);
		insert("FUTURO", "PENDING", ago(Duration.ofHours(1)), Instant.now().plus(Duration.ofMinutes(5)));

		assertThat(claim(10)).isEmpty();
	}

	@Test
	void naoPegaPendenteVelhoDemaisMesmoVencido() {
		insert("VELHO", "PENDING", ago(SIX_DAYS.plusHours(1)), ago(Duration.ofMinutes(1)));

		assertThat(claim(10)).isEmpty();
	}

	@Test
	void respeitaOLimiteEPegaPrimeiroQuemVenceuAntes() {
		insert("NOVO", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));
		long older = insert("ANTIGO", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(30)));

		List<ClaimedEvent> claimed = claim(1);

		assertThat(claimed).extracting(ClaimedEvent::id).containsExactly(older);
	}

	@Test
	void foraDeTransacaoRecusaPorqueATravaNaoValeria() {
		assertThatThrownBy(() -> repository.claimDue(10, SIX_DAYS))
				.isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void duasInstanciasAoMesmoTempoNuncaPegamAMesmaLinha() throws Exception {
		for (int i = 0; i < 6; i++) {
			insert("HP" + i, "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));
		}
		CountDownLatch firstClaimed = new CountDownLatch(1);
		CountDownLatch secondDone = new CountDownLatch(1);

		// A primeira pega 3 e segura a transação aberta enquanto a segunda tenta.
		CompletableFuture<List<Long>> first = CompletableFuture.supplyAsync(() -> tx.execute(s -> {
			List<Long> ids = ids(repository.claimDue(3, SIX_DAYS));
			firstClaimed.countDown();
			await(secondDone);
			return ids;
		}));
		await(firstClaimed);
		List<Long> second = tx.execute(s -> ids(repository.claimDue(10, SIX_DAYS)));
		secondDone.countDown();

		assertThat(first.get(10, TimeUnit.SECONDS)).hasSize(3).doesNotContainAnyElementsOf(second);
		assertThat(second).hasSize(3);
	}

	@Test
	void markSentFechaALinha() {
		long id = insert("HP1", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));
		jdbc.update("UPDATE inbound_event SET last_error = 'erro antigo' WHERE id = ?", id);

		repository.markSent(id);

		Map<String, Object> row = row(id);
		assertThat(row.get("status")).isEqualTo("SENT");
		assertThat(row.get("attempts")).isEqualTo(1);
		assertThat(row.get("sent_at")).isNotNull();
		assertThat(row.get("next_attempt_at")).isNull();
		assertThat(row.get("last_error")).isNull();
	}

	@Test
	void markRetryContinuaPendenteComNovaDataEOErro() {
		long id = insert("HP1", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));
		Instant next = Instant.now().plus(Duration.ofMinutes(5)).truncatedTo(ChronoUnit.MILLIS);

		repository.markRetry(id, next, "HTTP 500");

		Map<String, Object> row = row(id);
		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(1);
		assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isEqualTo(next);
		assertThat(row.get("last_error")).isEqualTo("HTTP 500");
	}

	@Test
	void markFailedTiraDaFilaEGuardaOErro() {
		long id = insert("HP1", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));

		repository.markFailed(id, "HTTP 400 code=100");

		Map<String, Object> row = row(id);
		assertThat(row.get("status")).isEqualTo("FAILED");
		assertThat(row.get("attempts")).isEqualTo(1);
		assertThat(row.get("next_attempt_at")).isNull();
		assertThat(row.get("last_error")).isEqualTo("HTTP 400 code=100");
	}

	@Test
	void erroGrandeECortadoNoLimite() {
		long id = insert("HP1", "PENDING", ago(Duration.ofHours(1)), ago(Duration.ofMinutes(1)));

		repository.markFailed(id, "x".repeat(2000));

		assertThat((String) row(id).get("last_error")).hasSize(DeliveryRepository.MAX_ERROR_LENGTH);
	}

	@Test
	void marcarLinhaQueNaoEstaPendenteEErroDeLogica() {
		long id = insert("HP1", "SENT", ago(Duration.ofHours(1)), null);

		assertThatThrownBy(() -> repository.markFailed(id, "x")).isInstanceOf(JdbcUpdateAffectedIncorrectNumberOfRowsException.class);
		assertThatThrownBy(() -> repository.markSent(id)).isInstanceOf(JdbcUpdateAffectedIncorrectNumberOfRowsException.class);
		assertThatThrownBy(() -> repository.markRetry(id, Instant.now(), "x"))
				.isInstanceOf(JdbcUpdateAffectedIncorrectNumberOfRowsException.class);
	}

	@Test
	void expiraPendenteEFailedVelhosEDeixaOResto() {
		long oldPending = insert("P_VELHO", "PENDING", ago(SIX_DAYS.plusHours(1)), ago(Duration.ofMinutes(1)));
		long oldFailed = insert("F_VELHO", "FAILED", ago(SIX_DAYS.plusHours(1)), null);
		long oldSent = insert("S_VELHO", "SENT", ago(SIX_DAYS.plusHours(1)), null);
		long newPending = insert("P_NOVO", "PENDING", ago(SIX_DAYS.minusHours(1)), ago(Duration.ofMinutes(1)));

		int expired = repository.expireOverdue(SIX_DAYS);

		assertThat(expired).isEqualTo(2);
		assertThat(row(oldPending).get("status")).isEqualTo("EXPIRED");
		assertThat(row(oldPending).get("next_attempt_at")).isNull();
		assertThat(row(oldFailed).get("status")).isEqualTo("EXPIRED");
		assertThat(row(oldSent).get("status")).isEqualTo("SENT");
		assertThat(row(newPending).get("status")).isEqualTo("PENDING");
	}

	@Test
	void requeueVoltaSoOFailedDentroDoPrazoEGuardaOErroComoHistorico() {
		long recent = insert("F_NOVO", "FAILED", ago(Duration.ofDays(2)), null);
		jdbc.update("UPDATE inbound_event SET attempts = 5, last_error = 'HTTP 400' WHERE id = ?", recent);
		long old = insert("F_VELHO", "FAILED", ago(SIX_DAYS.plusHours(1)), null);
		long sent = insert("S", "SENT", ago(Duration.ofDays(2)), null);

		int requeued = repository.requeueFailed(SIX_DAYS);

		assertThat(requeued).isEqualTo(1);
		Map<String, Object> row = row(recent);
		assertThat(row.get("status")).isEqualTo("PENDING");
		assertThat(row.get("attempts")).isEqualTo(0);
		assertThat(row.get("next_attempt_at")).isNotNull();
		assertThat(row.get("last_error")).isEqualTo("HTTP 400");
		assertThat(row(old).get("status")).isEqualTo("FAILED");
		assertThat(row(sent).get("status")).isEqualTo("SENT");
	}

	@Test
	void failedReenviadoVoltaASerPegoPeloJob() {
		insert("F", "FAILED", ago(Duration.ofDays(2)), null);

		repository.requeueFailed(SIX_DAYS);

		assertThat(claim(10)).hasSize(1);
	}

	@Test
	void truncateDeixaNuloENuloECurtoComoEsta() {
		assertThat(DeliveryRepository.truncate(null)).isNull();
		assertThat(DeliveryRepository.truncate("HTTP 500")).isEqualTo("HTTP 500");
	}

	private List<ClaimedEvent> claim(int limit) {
		return tx.execute(s -> repository.claimDue(limit, SIX_DAYS));
	}

	private long insert(String key, String status, Instant eventTime, Instant nextAttemptAt) {
		return jdbc.queryForObject("""
				INSERT INTO inbound_event
				    (source, source_event_key, event_name, event_time, external_event_id, payload, status, next_attempt_at)
				VALUES ('HOTMART', ?, 'Purchase', ?, ?, ?::jsonb, ?, ?)
				RETURNING id
				""", Long.class, key + ":PURCHASE_APPROVED", Timestamp.from(eventTime),
				"hotmart:" + key + ":purchase",
				"{\"source\":{},\"user_data\":{\"em\":\"hash-do-email\"},\"custom_data\":{\"value\":1500,\"currency\":\"BRL\"}}",
				status, nextAttemptAt == null ? null : Timestamp.from(nextAttemptAt));
	}

	private Map<String, Object> row(long id) {
		return jdbc.queryForMap(
				"SELECT status, attempts, next_attempt_at, last_error, sent_at FROM inbound_event WHERE id = ?", id);
	}

	private static Instant ago(Duration duration) {
		return Instant.now().minus(duration);
	}

	private static List<Long> ids(List<ClaimedEvent> events) {
		return events.stream().map(ClaimedEvent::id).toList();
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("a outra transação não respondeu");
			}
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

}
