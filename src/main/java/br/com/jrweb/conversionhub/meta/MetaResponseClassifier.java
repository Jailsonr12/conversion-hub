package br.com.jrweb.conversionhub.meta;

import java.util.Set;

import br.com.jrweb.conversionhub.meta.MetaSendResult.Status;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * J3: lê a resposta da Meta e decide o que fazer (E5). Lógica pura: entra no PIT.
 * Formatos reais em {@code docs/estudo-integracoes.md} ("Resultado do J0").
 *
 * <p>Ordem das regras, a primeira que bater vence:
 * <ol>
 * <li>2xx → {@code OK}</li>
 * <li>401/403 ou código de token/permissão → {@code CREDENTIAL}</li>
 * <li>5xx, 429, código de limite de uso ou {@code is_transient:true} → {@code TRANSIENT}</li>
 * <li>qualquer outro → {@code EVENT_ERROR}</li>
 * </ol>
 */
final class MetaResponseClassifier {

	/** 190 = token inválido/expirado; 102 = sessão; 10 = permissão. 200–299 também são permissão. */
	private static final Set<Integer> CREDENTIAL_CODES = Set.of(10, 102, 190);

	/** Limites de uso da Graph API: passam sozinhos. */
	private static final Set<Integer> RATE_LIMIT_CODES = Set.of(4, 17, 32, 613);

	static final int MAX_ERROR_LENGTH = 500;

	private final JsonMapper mapper;

	MetaResponseClassifier(JsonMapper mapper) {
		this.mapper = mapper;
	}

	MetaSendResult classify(int httpStatus, String body) {
		JsonNode json = parse(body);
		if (httpStatus >= 200 && httpStatus < 300) {
			return MetaSendResult.ok(json.path("events_received").asInt(0));
		}
		JsonNode error = json.path("error");
		int code = error.path("code").asInt(-1);
		String summary = summary(httpStatus, error);

		if (httpStatus == 401 || httpStatus == 403 || CREDENTIAL_CODES.contains(code)
				|| (code >= 200 && code <= 299)) {
			return MetaSendResult.failure(Status.CREDENTIAL, summary);
		}
		if (httpStatus >= 500 || httpStatus == 429 || RATE_LIMIT_CODES.contains(code)
				|| error.path("is_transient").asBoolean(false)) {
			return MetaSendResult.failure(Status.TRANSIENT, summary);
		}
		return MetaSendResult.failure(Status.EVENT_ERROR, summary);
	}

	/** Falha antes de haver resposta (timeout, conexão recusada): sempre transitória. */
	static MetaSendResult noResponse(Exception e) {
		// Só o tipo da falha: a mensagem pode trazer detalhes da requisição.
		return MetaSendResult.failure(Status.TRANSIENT, "sem resposta da Meta: " + e.getClass().getSimpleName());
	}

	private JsonNode parse(String body) {
		try {
			return mapper.readTree(body == null || body.isBlank() ? "{}" : body);
		}
		catch (JacksonException e) {
			// Ex.: página HTML de um proxy no meio do caminho.
			return mapper.createObjectNode();
		}
	}

	/** Códigos para investigar e o texto que a Meta escreveu para humanos. Sem o token, que nunca vem na resposta. */
	private static String summary(int httpStatus, JsonNode error) {
		StringBuilder text = new StringBuilder("HTTP ").append(httpStatus);
		append(text, "code", error.path("code"));
		append(text, "subcode", error.path("error_subcode"));
		append(text, "transient", error.path("is_transient"));
		append(text, "fbtrace", error.path("fbtrace_id"));
		String message = error.path("error_user_msg").asString("");
		if (message.isBlank()) {
			message = error.path("message").asString("");
		}
		if (!message.isBlank()) {
			text.append(": ").append(message);
		}
		return text.substring(0, Math.min(text.length(), MAX_ERROR_LENGTH));
	}

	private static void append(StringBuilder text, String name, JsonNode value) {
		if (!value.isMissingNode() && !value.isNull()) {
			text.append(' ').append(name).append('=').append(value.asString());
		}
	}

}
