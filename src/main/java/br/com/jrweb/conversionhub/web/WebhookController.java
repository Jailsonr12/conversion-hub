package br.com.jrweb.conversionhub.web;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import br.com.jrweb.conversionhub.event.CanonicalEvent;
import br.com.jrweb.conversionhub.event.InboundEventRepository;
import br.com.jrweb.conversionhub.event.InboundEventRepository.UpsertResult;
import br.com.jrweb.conversionhub.meta.UserDataHasher;
import br.com.jrweb.conversionhub.source.InvalidPayloadException;
import br.com.jrweb.conversionhub.source.WebhookSource;

/**
 * Porta de entrada de todas as plataformas. Não conhece nenhuma: acha o
 * adaptador pelo nome na URL e segue sempre os mesmos passos.
 *
 * <ol>
 * <li>adaptador desconhecido → 404</li>
 * <li>{@code authenticate} falhou → 401, não grava</li>
 * <li>{@code toEvent} não entendeu o corpo → 400, não grava</li>
 * <li>hash do comprador + upsert → 200 (inclusive para evento que não vai à Meta, D1)</li>
 * </ol>
 * Falha no banco não é tratada aqui: vira 500 e a plataforma reenvia (D2).
 */
@RestController
public class WebhookController {

	private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

	private final Map<String, WebhookSource> sources;

	private final UserDataHasher hasher;

	private final InboundEventRepository repository;

	public WebhookController(List<WebhookSource> sources, UserDataHasher hasher, InboundEventRepository repository) {
		// toMap falha na subida se dois adaptadores tiverem o mesmo nome.
		this.sources = sources.stream().collect(Collectors.toUnmodifiableMap(WebhookSource::name, Function.identity()));
		this.hasher = hasher;
		this.repository = repository;
	}

	@PostMapping("/webhooks/{source}")
	public ResponseEntity<Void> receive(@PathVariable("source") String sourceName,
			@RequestHeader HttpHeaders headers, @RequestBody(required = false) byte[] body) {

		WebhookSource source = sources.get(sourceName);
		if (source == null) {
			return ResponseEntity.notFound().build();
		}

		byte[] rawBody = body == null ? new byte[0] : body;
		if (!source.authenticate(headers, rawBody)) {
			log.warn("webhook {} recusado: autenticação falhou", source.name());
			return ResponseEntity.status(401).build();
		}

		CanonicalEvent event = source.toEvent(rawBody);
		Map<String, String> hashedUserData = event.userData() == null ? Map.of() : hasher.hash(event.userData());
		UpsertResult result = repository.upsert(event, hashedUserData);

		// Só identificadores: nada de comprador, payload ou segredo no log.
		log.info("webhook {} gravado: chave={}, status={}, recebido={}x", source.name(), event.sourceEventKey(),
				event.sendToMeta() ? "PENDING" : "SKIPPED", result.receivedCount());
		return ResponseEntity.ok().build();
	}

	@ExceptionHandler(InvalidPayloadException.class)
	ResponseEntity<Void> invalidPayload(InvalidPayloadException e) {
		log.warn("webhook recusado: {}", e.getMessage());
		return ResponseEntity.badRequest().build();
	}

}
