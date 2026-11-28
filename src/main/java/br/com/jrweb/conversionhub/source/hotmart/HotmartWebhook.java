package br.com.jrweb.conversionhub.source.hotmart;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Webhook 2.0 da Hotmart, só com os campos que o conversion-hub usa.
 * Campo desconhecido é ignorado: a Hotmart pode acrescentar campos sem
 * quebrar nada. O {@code hottok} do corpo não é mapeado de propósito (D4).
 *
 * <p>Formato confirmado com webhook real em 28/11/2026
 * (fixtures em {@code src/test/resources/fixtures/hotmart/}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HotmartWebhook(
		String id,
		String event,
		String version,
		// Eventos de compra mandam creation_date; os de área de membros (CLUB_*), creationDate.
		@JsonProperty("creation_date") @JsonAlias("creationDate") Long creationDate,
		Data data) {

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Data(Buyer buyer, Purchase purchase, Product product) {
	}

	/** Dados pessoais: o toString não mostra nenhum deles (LGPD). */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Buyer(
			String email,
			String name,
			@JsonProperty("first_name") String firstName,
			@JsonProperty("last_name") String lastName,
			@JsonProperty("checkout_phone_code") String checkoutPhoneCode,
			@JsonProperty("checkout_phone") String checkoutPhone,
			Address address) {

		@Override
		public String toString() {
			return "Buyer[***]";
		}

	}

	/** Endereço do comprador: dado pessoal, toString mascarado. */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Address(
			String city,
			String state,
			String zipcode,
			@JsonProperty("country_iso") String countryIso) {

		@Override
		public String toString() {
			return "Address[***]";
		}

	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Purchase(
			String transaction,
			String status,
			@JsonProperty("order_date") Long orderDate,
			@JsonProperty("approved_date") Long approvedDate,
			Price price) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Price(
			BigDecimal value,
			@JsonProperty("currency_value") String currency) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Product(Long id, String name) {
	}

}
