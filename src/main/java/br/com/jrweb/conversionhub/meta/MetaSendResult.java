package br.com.jrweb.conversionhub.meta;

/**
 * Resultado de um envio à Meta, já classificado pelo E5.
 *
 * @param status         o que o job deve fazer com o lote
 * @param eventsReceived quantos eventos a Meta aceitou (só em {@code OK})
 * @param error          resumo do erro para {@code last_error}: códigos e
 *                       {@code fbtrace_id}, nunca o token; {@code null} em {@code OK}
 */
public record MetaSendResult(Status status, int eventsReceived, String error) {

	public enum Status {
		/** A Meta aceitou: SENT. */
		OK,
		/** O evento tem problema (400, não transitório): FAILED, investigar (E9). */
		EVENT_ERROR,
		/** Falha passageira (5xx, 429, timeout): tentar de novo com backoff (E4). */
		TRANSIENT,
		/** Token ou permissão: não é culpa do evento; para o lote e avisa (E5). */
		CREDENTIAL
	}

	static MetaSendResult ok(int eventsReceived) {
		return new MetaSendResult(Status.OK, eventsReceived, null);
	}

	static MetaSendResult failure(Status status, String error) {
		return new MetaSendResult(status, 0, error);
	}

}
