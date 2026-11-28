package br.com.jrweb.conversionhub.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuração da Meta Conversions API (J1). Tudo vem de variável de
 * ambiente (ver application.properties). O token é segredo: nunca logar.
 *
 * @param pixelId       ID do conjunto de dados (pixel); só dígitos
 * @param accessToken   token da CAPI, gerado no portfólio do cliente
 * @param apiVersion    versão da Graph API, ex.: {@code v26.0}
 * @param testEventCode código do Test Events; {@code null} = envio real
 */
@Validated
@ConfigurationProperties("hub.meta")
public record MetaProperties(
		@NotBlank(message = "defina a variável de ambiente META_PIXEL_ID")
		@Pattern(regexp = "\\d+", message = "META_PIXEL_ID deve ter só dígitos (é o ID do conjunto de dados, não o token)")
		String pixelId,

		@NotBlank(message = "defina a variável de ambiente META_ACCESS_TOKEN")
		String accessToken,

		@NotBlank(message = "defina a variável de ambiente META_API_VERSION")
		@Pattern(regexp = "v\\d+\\.\\d+", message = "META_API_VERSION deve ter o formato vNN.N, ex.: v26.0")
		String apiVersion,

		String testEventCode) {

	public MetaProperties {
		// "${META_TEST_EVENT_CODE:}" sem a variável vira "": tratar como ausente.
		if (testEventCode != null && testEventCode.isBlank()) {
			testEventCode = null;
		}
	}

	/** {@code true} quando os eventos vão só para o Test Events, sem afetar campanha. */
	public boolean testMode() {
		return testEventCode != null;
	}

	// O toString padrão do record mostraria o token em qualquer log.
	@Override
	public String toString() {
		return "MetaProperties[pixelId=" + pixelId + ", accessToken=***, apiVersion=" + apiVersion
				+ ", testEventCode=" + testEventCode + "]";
	}

}
