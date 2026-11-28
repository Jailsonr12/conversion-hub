package br.com.jrweb.conversionhub.event;

import java.time.Instant;
import java.util.Map;

/**
 * Uma linha da {@code inbound_event} pega pelo job para envio (J4 lê, J2 monta).
 *
 * @param id              id da linha
 * @param attempts        quantas tentativas já houve (escolhe o próximo backoff, E4)
 * @param eventName       nome na Meta, ex.: {@code Purchase}
 * @param eventTime       quando a compra aconteceu (D3)
 * @param externalEventId vira o {@code event_id} da Meta (deduplicação)
 * @param payload         o JSON gravado: {@code source}, {@code user_data}
 *                        (só hash) e {@code custom_data}
 */
public record ClaimedEvent(long id, int attempts, String eventName, Instant eventTime, String externalEventId,
		Map<String, Object> payload) {

	// O payload tem hash de dado pessoal: fora do log.
	@Override
	public String toString() {
		return "ClaimedEvent[id=" + id + ", attempts=" + attempts + ", eventName=" + eventName + ", eventTime=" + eventTime
				+ ", externalEventId=" + externalEventId + ", payload=***]";
	}

}
