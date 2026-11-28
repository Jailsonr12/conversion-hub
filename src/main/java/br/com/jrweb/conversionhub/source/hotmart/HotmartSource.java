package br.com.jrweb.conversionhub.source.hotmart;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import br.com.jrweb.conversionhub.config.HotmartProperties;
import br.com.jrweb.conversionhub.event.CanonicalEvent;
import br.com.jrweb.conversionhub.event.UserData;
import br.com.jrweb.conversionhub.source.InvalidPayloadException;
import br.com.jrweb.conversionhub.source.WebhookSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adaptador da Hotmart (webhook 2.0). Decisões D1–D7 em
 * docs/plano-endpoint-hotmart.md.
 */
@Component
public class HotmartSource implements WebhookSource {

	static final String SOURCE = "HOTMART";

	static final String HOTTOK_HEADER = "X-Hotmart-Hottok";

	private static final String PURCHASE_APPROVED = "PURCHASE_APPROVED";

	private static final Logger log = LoggerFactory.getLogger(HotmartSource.class);

	private final byte[] expectedHottok;

	private final JsonMapper mapper;

	public HotmartSource(HotmartProperties properties, JsonMapper mapper) {
		this.expectedHottok = properties.hottok().getBytes(StandardCharsets.UTF_8);
		this.mapper = mapper;
	}

	@Override
	public String name() {
		return "hotmart";
	}

	@Override
	public boolean authenticate(HttpHeaders headers, byte[] rawBody) {
		String received = headers.getFirst(HOTTOK_HEADER);
		if (received == null) {
			return false;
		}
		// Tempo constante: a comparação não revela quantos caracteres acertaram.
		return MessageDigest.isEqual(expectedHottok, received.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public CanonicalEvent toEvent(byte[] rawBody) {
		HotmartWebhook webhook = parse(rawBody);
		String event = require(webhook.event(), "event");
		HotmartWebhook.Data data = webhook.data();
		HotmartWebhook.Purchase purchase = data == null ? null : data.purchase();
		HotmartWebhook.Buyer buyer = data == null ? null : data.buyer();
		String transaction = purchase == null ? null : blankToNull(purchase.transaction());

		boolean sendToMeta = PURCHASE_APPROVED.equals(event) && transaction != null;
		String sourceEventKey = sourceEventKey(webhook, event, transaction);

		if (PURCHASE_APPROVED.equals(event) && hasNoContact(buyer)) {
			// D7: provável campo renomeado pela Hotmart. Sem dado pessoal no log.
			log.warn("Hotmart {} sem e-mail e sem telefone: id={}, chave={}", event, webhook.id(), sourceEventKey);
		}

		return new CanonicalEvent(
				SOURCE,
				sourceEventKey,
				sendToMeta ? "Purchase" : event,
				eventTime(webhook, purchase),
				externalEventId(event, transaction, sourceEventKey),
				sendToMeta,
				userData(buyer),
				purchase == null || purchase.price() == null ? null : purchase.price().value(),
				purchase == null || purchase.price() == null ? null : purchase.price().currency(),
				sanitizedPayload(webhook));
	}

	private HotmartWebhook parse(byte[] rawBody) {
		try {
			HotmartWebhook webhook = mapper.readValue(rawBody, HotmartWebhook.class);
			if (webhook == null) {
				throw new InvalidPayloadException("corpo vazio");
			}
			return webhook;
		}
		catch (JacksonException e) {
			// Não repassa a mensagem do Jackson: ela pode citar trechos do corpo.
			throw new InvalidPayloadException("JSON inválido da Hotmart");
		}
	}

	/** D6: com compra, a transação + evento (estável em reenvio); sem compra, o id do envelope. */
	private static String sourceEventKey(HotmartWebhook webhook, String event, String transaction) {
		if (transaction != null) {
			return transaction + ":" + event;
		}
		return require(webhook.id(), "id");
	}

	/** D3: data de aprovação; senão a de criação. Ambas em ms. */
	private static Instant eventTime(HotmartWebhook webhook, HotmartWebhook.Purchase purchase) {
		Long millis = purchase != null && purchase.approvedDate() != null
				? purchase.approvedDate()
				: webhook.creationDate();
		if (millis == null) {
			throw new InvalidPayloadException("evento sem data");
		}
		return Instant.ofEpochMilli(millis);
	}

	private static String externalEventId(String event, String transaction, String sourceEventKey) {
		if (PURCHASE_APPROVED.equals(event) && transaction != null) {
			return "hotmart:" + transaction + ":purchase";
		}
		return "hotmart:" + sourceEventKey;
	}

	private static UserData userData(HotmartWebhook.Buyer buyer) {
		if (buyer == null) {
			return null;
		}
		HotmartWebhook.Address address = buyer.address();
		return new UserData(
				buyer.email(),
				phone(buyer),
				buyer.firstName(),
				buyer.lastName(),
				address == null ? null : address.city(),
				address == null ? null : address.state(),
				address == null ? null : address.zipcode(),
				address == null ? null : address.countryIso());
	}

	/** A Hotmart manda o DDD e o número separados. */
	private static String phone(HotmartWebhook.Buyer buyer) {
		String code = blankToNull(buyer.checkoutPhoneCode());
		String number = blankToNull(buyer.checkoutPhone());
		if (number == null) {
			return null;
		}
		return code == null ? number : code + number;
	}

	private static boolean hasNoContact(HotmartWebhook.Buyer buyer) {
		return buyer == null || (blankToNull(buyer.email()) == null && blankToNull(buyer.checkoutPhone()) == null);
	}

	/**
	 * D4 por lista de permitidos: só entram campos conhecidos e sem dado
	 * pessoal. O comprador e o hottok nunca entram; campo novo da Hotmart
	 * também não.
	 */
	private static Map<String, Object> sanitizedPayload(HotmartWebhook webhook) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("id", webhook.id());
		payload.put("event", webhook.event());
		payload.put("version", webhook.version());
		payload.put("creation_date", webhook.creationDate());
		HotmartWebhook.Data data = webhook.data();
		if (data != null && data.purchase() != null) {
			HotmartWebhook.Purchase purchase = data.purchase();
			Map<String, Object> p = new LinkedHashMap<>();
			p.put("transaction", purchase.transaction());
			p.put("status", purchase.status());
			p.put("order_date", purchase.orderDate());
			p.put("approved_date", purchase.approvedDate());
			if (purchase.price() != null) {
				Map<String, Object> price = new LinkedHashMap<>();
				price.put("value", purchase.price().value());
				price.put("currency", purchase.price().currency());
				p.put("price", price);
			}
			payload.put("purchase", p);
		}
		if (data != null && data.product() != null) {
			Map<String, Object> product = new LinkedHashMap<>();
			product.put("id", data.product().id());
			product.put("name", data.product().name());
			payload.put("product", product);
		}
		return payload;
	}

	private static String require(String value, String field) {
		if (blankToNull(value) == null) {
			throw new InvalidPayloadException("evento da Hotmart sem " + field);
		}
		return value;
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value;
	}

}
