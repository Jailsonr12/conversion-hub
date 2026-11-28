package br.com.jrweb.conversionhub.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * T1: sem HOTMART_HOTTOK a aplicação não sobe, e a mensagem diz o que falta.
 * Usa um contexto mínimo (sem banco), só com a configuração da Hotmart.
 */
class HotmartPropertiesTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(Config.class);

	@Test
	void semAVariavelNaoSobeEAMensagemDizQualFalta() {
		// Mesma forma do application.properties, com uma variável que não existe.
		runner.withPropertyValues("hub.hotmart.hottok=${HOTMART_HOTTOK_INEXISTENTE_NO_TESTE:}")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(allMessages(context.getStartupFailure()))
							.contains("defina a variável de ambiente HOTMART_HOTTOK");
				});
	}

	@Test
	void placeholderSemPadraoViraTextoLiteralPorIssoOPadraoVazioEObrigatorio() {
		// Documenta o bug que o ":" evita: sem padrão, o valor vira o próprio texto.
		runner.withPropertyValues("hub.hotmart.hottok=${HOTMART_HOTTOK_INEXISTENTE_NO_TESTE}")
				.run(context -> assertThat(context.getBean(HotmartProperties.class).hottok())
						.isEqualTo("${HOTMART_HOTTOK_INEXISTENTE_NO_TESTE}"));
	}

	@Test
	void comAVariavelVaziaNaoSobe() {
		runner.withPropertyValues("hub.hotmart.hottok=")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(allMessages(context.getStartupFailure())).contains("hub.hotmart.hottok");
				});
	}

	@Test
	void comAVariavelSobeComOValor() {
		runner.withPropertyValues("hub.hotmart.hottok=HOTTOK_DE_TESTE")
				.run(context -> assertThat(context.getBean(HotmartProperties.class).hottok())
						.isEqualTo("HOTTOK_DE_TESTE"));
	}

	@Test
	void toStringNaoMostraOSegredo() {
		assertThat(new HotmartProperties("HOTTOK_DE_TESTE").toString())
				.doesNotContain("HOTTOK_DE_TESTE");
	}

	private static String allMessages(Throwable error) {
		StringBuilder messages = new StringBuilder();
		for (Throwable t = error; t != null; t = t.getCause()) {
			messages.append(t.getMessage()).append('\n');
		}
		return messages.toString();
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(HotmartProperties.class)
	static class Config {
	}

}
