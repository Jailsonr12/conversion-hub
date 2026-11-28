package br.com.jrweb.conversionhub.meta;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * J5: chama o {@link MetaDeliveryJob} de tempos em tempos. Desligável com
 * {@code hub.meta.job.enabled=false} (os testes desligam e chamam o job na mão).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "hub.meta.job.enabled", havingValue = "true", matchIfMissing = true)
public class MetaDeliveryScheduler {

	private final MetaDeliveryJob job;

	public MetaDeliveryScheduler(MetaDeliveryJob job) {
		this.job = job;
	}

	// fixedDelay: a próxima rodada só começa 1 min depois do fim da anterior.
	@Scheduled(fixedDelayString = "${hub.meta.job.delay:60s}", initialDelayString = "${hub.meta.job.initial-delay:30s}")
	public void run() {
		job.runOnce();
	}

}
