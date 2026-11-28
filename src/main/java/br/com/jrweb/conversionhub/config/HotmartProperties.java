package br.com.jrweb.conversionhub.config;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuração da Hotmart. O hottok vem da variável de ambiente
 * {@code HOTMART_HOTTOK} (ver application.properties) e é segredo:
 * nunca logar.
 */
@Validated
@ConfigurationProperties("hub.hotmart")
public record HotmartProperties(
		@NotBlank(message = "defina a variável de ambiente HOTMART_HOTTOK") String hottok) {

	// O toString padrão do record mostraria o segredo em qualquer log.
	@Override
	public String toString() {
		return "HotmartProperties[hottok=***]";
	}

}
