package br.com.jrweb.conversionhub.meta;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import br.com.jrweb.conversionhub.config.MetaProperties;
import tools.jackson.databind.json.JsonMapper;

/**
 * J3: manda um lote à CAPI ({@code POST /{versão}/{pixel}/events}) e devolve
 * o resultado classificado. Não loga nada: quem loga é o job (J5/J6).
 *
 * <p>O token vai no header {@code Authorization}, nunca na URL: assim não
 * aparece em log de proxy nem em mensagem de exceção.
 */
@Component
public class MetaClient {

	private final MetaProperties properties;

	private final JsonMapper mapper;

	private final MetaResponseClassifier classifier;

	private final RestClient http;

	public MetaClient(MetaProperties properties, JsonMapper mapper,
			@Value("${hub.meta.graph-url:https://graph.facebook.com}") String graphUrl,
			@Value("${hub.meta.timeout:10s}") Duration timeout) {
		this.properties = properties;
		this.mapper = mapper;
		this.classifier = new MetaResponseClassifier(mapper);
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(timeout).build());
		factory.setReadTimeout(timeout);
		this.http = RestClient.builder().baseUrl(graphUrl).requestFactory(factory).build();
	}

	/** @param body corpo montado pelo {@link MetaEventMapper} */
	public MetaSendResult send(Map<String, Object> body) {
		try {
			return http.post()
					.uri("/{version}/{pixel}/events", properties.apiVersion(), properties.pixelId())
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.accessToken())
					.contentType(MediaType.APPLICATION_JSON)
					.body(mapper.writeValueAsString(body))
					.exchange((request, response) -> classifier.classify(response.getStatusCode().value(),
							readBody(response.getBody().readAllBytes())));
		}
		catch (RestClientException e) {
			return MetaResponseClassifier.noResponse(e);
		}
	}

	private static String readBody(byte[] bytes) throws IOException {
		return new String(bytes, StandardCharsets.UTF_8);
	}

}
