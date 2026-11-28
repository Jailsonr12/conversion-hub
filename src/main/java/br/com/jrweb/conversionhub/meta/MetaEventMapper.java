package br.com.jrweb.conversionhub.meta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import br.com.jrweb.conversionhub.config.MetaProperties;
import br.com.jrweb.conversionhub.event.ClaimedEvent;

/**
 * J2: monta o corpo da requisição da CAPI a partir das linhas gravadas.
 * Lógica pura: não chama a Meta, não refaz hash, não vê dado aberto.
 *
 * <pre>
 * {"data": [{event_name, event_time, event_id, action_source, user_data, custom_data}, ...],
 *  "test_event_code": "TEST..."}   ← só no modo de teste
 * </pre>
 * O token não vai no corpo: é do cliente HTTP (J3).
 */
@Component
public class MetaEventMapper {

	/**
	 * E1 provisória: a compra acontece numa página (o checkout da Hotmart),
	 * então {@code website} é verdadeiro. Se a Meta recusar por falta de
	 * user agent, o evento vira FAILED (E9) e o J0 decide o valor final.
	 */
	static final String ACTION_SOURCE = "website";

	private final MetaProperties properties;

	public MetaEventMapper(MetaProperties properties) {
		this.properties = properties;
	}

	public Map<String, Object> toRequestBody(List<ClaimedEvent> events) {
		if (events.isEmpty()) {
			throw new IllegalArgumentException("lote vazio: nada a enviar");
		}
		List<Map<String, Object>> data = new ArrayList<>();
		for (ClaimedEvent event : events) {
			data.add(toServerEvent(event));
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("data", data);
		if (properties.testMode()) {
			body.put("test_event_code", properties.testEventCode());
		}
		return body;
	}

	private static Map<String, Object> toServerEvent(ClaimedEvent event) {
		Map<String, Object> server = new LinkedHashMap<>();
		server.put("event_name", event.eventName());
		// A Meta quer segundos; o banco guarda o instante exato.
		server.put("event_time", event.eventTime().getEpochSecond());
		server.put("event_id", event.externalEventId());
		server.put("action_source", ACTION_SOURCE);
		server.put("user_data", stringsOnly(event.payload().get("user_data")));
		Map<String, Object> customData = withoutNulls(event.payload().get("custom_data"));
		if (!customData.isEmpty()) {
			server.put("custom_data", customData);
		}
		return server;
	}

	/** Copia os hashes como estão: nada é refeito nem aberto aqui. */
	private static Map<String, String> stringsOnly(Object value) {
		Map<String, String> result = new LinkedHashMap<>();
		if (value instanceof Map<?, ?> map) {
			map.forEach((k, v) -> {
				if (v instanceof String s && !s.isBlank()) {
					result.put(String.valueOf(k), s);
				}
			});
		}
		return result;
	}

	private static Map<String, Object> withoutNulls(Object value) {
		Map<String, Object> result = new LinkedHashMap<>();
		if (value instanceof Map<?, ?> map) {
			map.forEach((k, v) -> {
				if (v != null) {
					result.put(String.valueOf(k), v);
				}
			});
		}
		return result;
	}

}
