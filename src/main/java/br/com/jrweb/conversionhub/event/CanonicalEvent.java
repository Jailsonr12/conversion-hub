package br.com.jrweb.conversionhub.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * Evento padrão, igual para qualquer plataforma. Do adaptador em diante,
 * ninguém sabe de onde veio. Vive só em memória: o {@link UserData} ainda
 * está aberto, e o núcleo faz o hash antes de gravar.
 *
 * @param source          plataforma de origem, ex.: {@code HOTMART}
 * @param sourceEventKey  chave de idempotência na origem (D6)
 * @param eventName       {@code Purchase} quando vai para a Meta; senão o nome original do evento
 * @param eventTime       quando aconteceu na origem (D3)
 * @param externalEventId {@code event_id} enviado à Meta (deduplicação)
 * @param sendToMeta      {@code false} vira status {@code SKIPPED} (D1, D5)
 * @param userData        dados abertos do comprador, ou {@code null} se o evento não tem comprador
 * @param value           valor da compra, ou {@code null}
 * @param currency        moeda ISO-4217, ou {@code null}
 * @param sanitizedPayload dados da origem que podem ser gravados: sem dado pessoal e sem segredo (D4)
 */
public record CanonicalEvent(
		String source,
		String sourceEventKey,
		String eventName,
		Instant eventTime,
		String externalEventId,
		boolean sendToMeta,
		UserData userData,
		BigDecimal value,
		String currency,
		Map<String, Object> sanitizedPayload) {
}
