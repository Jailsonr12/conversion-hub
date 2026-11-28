package br.com.jrweb.conversionhub.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * J1: sem pixel ou token a aplicação não sobe e diz qual variável falta;
 * o token nunca aparece no toString. Contexto mínimo, sem banco.
 */
class MetaPropertiesTest {

	// Mesma forma do application.properties, com variáveis que não existem.
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(Config.class)
			.withPropertyValues(
					"hub.meta.pixel-id=${META_PIXEL_ID_INEXISTENTE_NO_TESTE:}",
					"hub.meta.access-token=${META_ACCESS_TOKEN_INEXISTENTE_NO_TESTE:}",
					"hub.meta.api-version=${META_API_VERSION_INEXISTENTE_NO_TESTE:v26.0}",
					"hub.meta.test-event-code=${META_TEST_EVENT_CODE_INEXISTENTE_NO_TESTE:}");

	@Test
	void semPixelNaoSobeEAMensagemDizQualFalta() {
		runner.withPropertyValues("hub.meta.access-token=TOKEN_DE_TESTE").run(context -> {
			assertThat(context).hasFailed();
			assertThat(allMessages(context.getStartupFailure()))
					.contains("defina a variável de ambiente META_PIXEL_ID");
		});
	}

	@Test
	void semTokenNaoSobeEAMensagemDizQualFalta() {
		runner.withPropertyValues("hub.meta.pixel-id=1234567890").run(context -> {
			assertThat(context).hasFailed();
			assertThat(allMessages(context.getStartupFailure()))
					.contains("defina a variável de ambiente META_ACCESS_TOKEN");
		});
	}

	@Test
	void tokenColadoNoLugarDoPixelNaoSobe() {
		runner.withPropertyValues("hub.meta.pixel-id=EAAtokenNoLugarErrado", "hub.meta.access-token=TOKEN_DE_TESTE")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(allMessages(context.getStartupFailure())).contains("META_PIXEL_ID deve ter só dígitos");
				});
	}

	@Test
	void versaoForaDoFormatoNaoSobe() {
		runner.withPropertyValues(valid("hub.meta.api-version=26")).run(context -> {
			assertThat(context).hasFailed();
			assertThat(allMessages(context.getStartupFailure())).contains("META_API_VERSION deve ter o formato");
		});
	}

	@Test
	void comPixelETokenSobeComVersaoPadraoESemModoDeTeste() {
		runner.withPropertyValues(valid()).run(context -> {
			MetaProperties meta = context.getBean(MetaProperties.class);
			assertThat(meta.pixelId()).isEqualTo("1234567890");
			assertThat(meta.accessToken()).isEqualTo("TOKEN_DE_TESTE");
			assertThat(meta.apiVersion()).isEqualTo("v26.0");
			assertThat(meta.testEventCode()).isNull();
			assertThat(meta.testMode()).isFalse();
		});
	}

	@Test
	void comCodigoDeTesteLigaOModoDeTeste() {
		runner.withPropertyValues(valid("hub.meta.test-event-code=TEST12345")).run(context -> {
			MetaProperties meta = context.getBean(MetaProperties.class);
			assertThat(meta.testEventCode()).isEqualTo("TEST12345");
			assertThat(meta.testMode()).isTrue();
		});
	}

	@Test
	void codigoDeTesteSoComEspacosContaComoAusente() {
		assertThat(new MetaProperties("1", "t", "v26.0", "  ").testMode()).isFalse();
	}

	@Test
	void toStringNaoMostraOToken() {
		String text = new MetaProperties("1234567890", "TOKEN_DE_TESTE", "v26.0", "TEST12345").toString();
		assertThat(text).doesNotContain("TOKEN_DE_TESTE").contains("1234567890").contains("TEST12345");
	}

	private static String[] valid(String... extra) {
		String[] base = { "hub.meta.pixel-id=1234567890", "hub.meta.access-token=TOKEN_DE_TESTE" };
		String[] all = new String[base.length + extra.length];
		System.arraycopy(base, 0, all, 0, base.length);
		System.arraycopy(extra, 0, all, base.length, extra.length);
		return all;
	}

	private static String allMessages(Throwable error) {
		StringBuilder messages = new StringBuilder();
		for (Throwable t = error; t != null; t = t.getCause()) {
			messages.append(t.getMessage()).append('\n');
		}
		return messages.toString();
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(MetaProperties.class)
	static class Config {
	}

}
