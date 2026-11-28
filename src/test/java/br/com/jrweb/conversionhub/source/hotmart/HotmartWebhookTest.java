package br.com.jrweb.conversionhub.source.hotmart;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** T2: o JSON real da Hotmart vira objeto, e campo novo não quebra. */
class HotmartWebhookTest {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void compraAprovadaViraObjetoComOsCamposUsados() throws IOException {
		HotmartWebhook webhook = read("purchase-approved.json");

		assertThat(webhook.event()).isEqualTo("PURCHASE_APPROVED");
		assertThat(webhook.id()).isNotBlank();
		assertThat(webhook.version()).isEqualTo("2.0.0");
		assertThat(webhook.creationDate()).isPositive();

		HotmartWebhook.Purchase purchase = webhook.data().purchase();
		assertThat(purchase.transaction()).isEqualTo("HP16015479281022");
		assertThat(purchase.approvedDate()).isEqualTo(1511783346000L);
		assertThat(purchase.price().value()).isEqualByComparingTo(new BigDecimal("1500"));
		assertThat(purchase.price().currency()).isEqualTo("BRL");

		HotmartWebhook.Buyer buyer = webhook.data().buyer();
		assertThat(buyer.email()).isEqualTo("comprador.teste@example.com");
		assertThat(buyer.checkoutPhoneCode()).isEqualTo("51");
		assertThat(buyer.checkoutPhone()).isEqualTo("999998888");
	}

	@Test
	void reembolsoTemATransacaoDaCompra() throws IOException {
		HotmartWebhook webhook = read("purchase-refunded.json");

		assertThat(webhook.event()).isEqualTo("PURCHASE_REFUNDED");
		assertThat(webhook.data().purchase().transaction()).isNotBlank();
	}

	@Test
	void eventoSemCompraViraObjetoSemPurchase() throws IOException {
		HotmartWebhook webhook = read("club-first-access.json");

		assertThat(webhook.event()).isEqualTo("CLUB_FIRST_ACCESS");
		assertThat(webhook.id()).isNotBlank();
		assertThat(webhook.data().purchase()).isNull();
		// CLUB_* manda "creationDate" (camelCase), não "creation_date".
		assertThat(webhook.creationDate()).isPositive();
	}

	@Test
	void campoNovoNaoQuebra() {
		String json = """
				{
				  "id": "abc",
				  "event": "PURCHASE_APPROVED",
				  "campo_que_a_hotmart_criou_amanha": 1,
				  "data": {
				    "purchase": { "transaction": "HP1", "outro_campo_novo": { "x": true } }
				  }
				}
				""";

		HotmartWebhook webhook = mapper.readValue(json, HotmartWebhook.class);

		assertThat(webhook.data().purchase().transaction()).isEqualTo("HP1");
	}

	@Test
	void toStringNaoMostraDadoPessoalNemOHottok() throws IOException {
		String text = read("purchase-approved.json").toString();

		assertThat(text)
				.doesNotContain("comprador.teste@example.com")
				.doesNotContain("999998888")
				.doesNotContain("Comprador")
				.doesNotContain("90000000")
				.doesNotContain("HOTTOK_DE_TESTE");
	}

	private HotmartWebhook read(String fixture) throws IOException {
		try (InputStream in = getClass().getResourceAsStream("/fixtures/hotmart/" + fixture)) {
			return mapper.readValue(in, HotmartWebhook.class);
		}
	}

}
