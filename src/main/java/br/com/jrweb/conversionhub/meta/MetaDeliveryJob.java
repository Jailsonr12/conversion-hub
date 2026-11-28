package br.com.jrweb.conversionhub.meta;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import br.com.jrweb.conversionhub.event.ClaimedEvent;
import br.com.jrweb.conversionhub.event.DeliveryRepository;

/**
 * J5: uma rodada do envio para a Meta. Quem chama de minuto em minuto é o
 * {@link MetaDeliveryScheduler}; os testes chamam {@link #runOnce()} direto.
 *
 * <ol>
 * <li>expira o que passou de 6 dias (E3, E10)</li>
 * <li>pega até 50 {@code PENDING} vencidos, travados (E6, E7)</li>
 * <li>manda o lote; se a Meta recusar o lote por erro de evento, manda um por um (E12)</li>
 * <li>marca cada um: {@code SENT}, retry com backoff (E4) ou {@code FAILED} (E9)</li>
 * </ol>
 * O log só tem contagens, ids e chaves: nunca token, hash ou payload.
 */
@Component
public class MetaDeliveryJob {

	private static final Logger log = LoggerFactory.getLogger(MetaDeliveryJob.class);

	/** E3: 1 dia de margem antes do limite de 7 da Meta. */
	static final Duration MAX_AGE = Duration.ofDays(6);

	/** E6: bem abaixo do limite de 1.000 da Meta. */
	static final int BATCH_SIZE = 50;

	/** E4: espera depois da 1ª, 2ª... falha. Depois da última, FAILED (~15 h no total). */
	static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
			Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12));

	private final DeliveryRepository repository;

	private final MetaEventMapper mapper;

	private final MetaClient client;

	private final TransactionTemplate tx;

	public MetaDeliveryJob(DeliveryRepository repository, MetaEventMapper mapper, MetaClient client,
			TransactionTemplate tx) {
		this.repository = repository;
		this.mapper = mapper;
		this.client = client;
		this.tx = tx;
	}

	public RunSummary runOnce() {
		int expired = repository.expireOverdue(MAX_AGE);
		if (expired > 0) {
			log.warn("job meta: {} evento(s) passaram de {} dias sem envio e viraram EXPIRED", expired,
					MAX_AGE.toDays());
		}
		// A trava do claimDue vale até o fim desta transação, que inclui o POST.
		RunSummary summary = tx.execute(status -> deliver(repository.claimDue(BATCH_SIZE, MAX_AGE)));
		summary = summary.withExpired(expired);
		if (summary.total() > 0) {
			log.info("job meta: enviados={}, retry={}, failed={}, expirados={}, credencial={}", summary.sent(),
					summary.retried(), summary.failed(), summary.expired(), summary.credentialError());
		}
		return summary;
	}

	private RunSummary deliver(List<ClaimedEvent> events) {
		RunSummary summary = RunSummary.EMPTY;
		if (events.isEmpty()) {
			return summary;
		}
		MetaSendResult result = client.send(mapper.toRequestBody(events));
		if (result.status() == MetaSendResult.Status.EVENT_ERROR && events.size() > 1) {
			// E12: um evento ruim derruba o lote inteiro. Um por um, só ele vira FAILED.
			for (ClaimedEvent event : events) {
				summary = summary.plus(deliver(List.of(event)));
			}
			return summary;
		}
		for (ClaimedEvent event : events) {
			summary = summary.plus(mark(event, result));
		}
		return summary;
	}

	private RunSummary mark(ClaimedEvent event, MetaSendResult result) {
		switch (result.status()) {
			case OK -> {
				repository.markSent(event.id());
				return RunSummary.EMPTY.withSent(1);
			}
			case EVENT_ERROR -> {
				return fail(event, result.error());
			}
			case TRANSIENT -> {
				if (event.attempts() >= BACKOFF.size()) {
					return fail(event, result.error());
				}
				repository.markRetry(event.id(), Instant.now().plus(backoff(event.attempts())), result.error());
				return RunSummary.EMPTY.withRetried(1);
			}
			case CREDENTIAL -> {
				// Não é culpa do evento: não gasta tentativa, fica PENDING (E5).
				log.error("job meta: a Meta recusou o token ou a permissão; evento {} continua PENDING: {}",
						event.externalEventId(), result.error());
				return RunSummary.EMPTY.withCredentialError();
			}
			default -> throw new IllegalStateException("status desconhecido: " + result.status());
		}
	}

	private RunSummary fail(ClaimedEvent event, String error) {
		repository.markFailed(event.id(), error);
		// E9/E11: FAILED é alerta, alguém precisa investigar.
		log.error("job meta: evento {} (id {}) virou FAILED, investigar e reenviar: {}", event.externalEventId(),
				event.id(), error);
		return RunSummary.EMPTY.withFailed(1);
	}

	/** @param attempts tentativas antes desta falha (0 = falhou o primeiro envio) */
	static Duration backoff(int attempts) {
		return BACKOFF.get(attempts);
	}

	/** O que uma rodada fez. Serve aos testes e ao log. */
	public record RunSummary(int sent, int retried, int failed, int expired, boolean credentialError) {

		static final RunSummary EMPTY = new RunSummary(0, 0, 0, 0, false);

		int total() {
			return sent + retried + failed + expired + (credentialError ? 1 : 0);
		}

		RunSummary plus(RunSummary other) {
			return new RunSummary(sent + other.sent, retried + other.retried, failed + other.failed,
					expired + other.expired, credentialError || other.credentialError);
		}

		RunSummary withSent(int n) {
			return new RunSummary(sent + n, retried, failed, expired, credentialError);
		}

		RunSummary withRetried(int n) {
			return new RunSummary(sent, retried + n, failed, expired, credentialError);
		}

		RunSummary withFailed(int n) {
			return new RunSummary(sent, retried, failed + n, expired, credentialError);
		}

		RunSummary withExpired(int n) {
			return new RunSummary(sent, retried, failed, expired + n, credentialError);
		}

		RunSummary withCredentialError() {
			return new RunSummary(sent, retried, failed, expired, true);
		}

	}

}
