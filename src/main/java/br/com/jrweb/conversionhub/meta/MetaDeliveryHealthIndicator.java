package br.com.jrweb.conversionhub.meta;

import java.time.Duration;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import br.com.jrweb.conversionhub.event.DeliveryRepository;
import br.com.jrweb.conversionhub.event.DeliveryRepository.Backlog;

/**
 * J6.5 (E11): {@code /actuator/health} fica {@code DOWN} enquanto houver
 * venda {@code FAILED} ou {@code PENDING} atrasada há mais de 1 h. Um monitor
 * externo consulta o health e avisa.
 *
 * <p>As contagens vão nos detalhes, que o endpoint público não mostra
 * ({@code show-details=never}): quem está de fora vê só {@code UP}/{@code DOWN}.
 * O que fazer com o {@code DOWN}: {@code docs/runbook-reenvio.md}.
 */
@Component
public class MetaDeliveryHealthIndicator implements HealthIndicator {

	/** E11: abaixo disso, um PENDING ainda está dentro do backoff normal. */
	static final Duration OVERDUE_AFTER = Duration.ofHours(1);

	private final DeliveryRepository repository;

	public MetaDeliveryHealthIndicator(DeliveryRepository repository) {
		this.repository = repository;
	}

	@Override
	public Health health() {
		Backlog backlog = repository.backlog(OVERDUE_AFTER);
		Health.Builder builder = backlog.healthy() ? Health.up() : Health.down();
		return builder.withDetail("failed", backlog.failed())
				.withDetail("pendingOverdue", backlog.overduePending())
				.build();
	}

}
