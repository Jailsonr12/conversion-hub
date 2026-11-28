package br.com.jrweb.conversionhub.source;

import org.springframework.http.HttpHeaders;

import br.com.jrweb.conversionhub.event.CanonicalEvent;

/**
 * Um adaptador por plataforma (Hotmart, Kiwify, Shopify...). Só ele conhece
 * o formato e a autenticação da plataforma. Plataforma nova = classe nova
 * que implementa esta interface; o controller e o núcleo não mudam.
 */
public interface WebhookSource {

	/** Nome na URL: {@code POST /webhooks/{name}}. Minúsculo. */
	String name();

	/**
	 * Confere se a requisição veio mesmo da plataforma. Recebe o corpo cru
	 * porque algumas plataformas assinam o corpo (HMAC), como a Shopify.
	 * Deve comparar segredos em tempo constante.
	 */
	boolean authenticate(HttpHeaders headers, byte[] rawBody);

	/**
	 * Traduz o corpo para o evento padrão. Todo evento autenticado vira um
	 * {@link CanonicalEvent}; os que não vão para a Meta saem com
	 * {@code sendToMeta = false}.
	 *
	 * @throws InvalidPayloadException se o corpo não for um evento legível
	 */
	CanonicalEvent toEvent(byte[] rawBody);

}
