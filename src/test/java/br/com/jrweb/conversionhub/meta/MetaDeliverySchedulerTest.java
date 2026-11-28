package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** J5: o agendamento liga por padrão e desliga com hub.meta.job.enabled=false. */
class MetaDeliverySchedulerTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of())
			.withConfiguration(UserConfigurations.of(MetaDeliveryScheduler.class))
			.withBean(MetaDeliveryJob.class, () -> mock(MetaDeliveryJob.class))
			// Rodada só daqui a 1 h: o teste não pode disparar o job de verdade.
			.withPropertyValues("hub.meta.job.initial-delay=1h");

	@Test
	void ligadoPorPadrao() {
		runner.run(context -> assertThat(context).hasSingleBean(MetaDeliveryScheduler.class));
	}

	@Test
	void desligadoComAPropriedade() {
		runner.withPropertyValues("hub.meta.job.enabled=false")
				.run(context -> assertThat(context).doesNotHaveBean(MetaDeliveryScheduler.class));
	}

}
