package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import br.com.jrweb.conversionhub.config.MetaProperties;
import br.com.jrweb.conversionhub.event.ClaimedEvent;

/** J2: linha gravada → corpo da CAPI. Mesmos valores da fixture purchase-approved. */
class MetaEventMapperTest {

	private static final String EMAIL_HASH = "8ff54eea0000000000000000000000000000000000000000000000000000e9d6";

	private static final String PHONE_HASH = "197aea5a0000000000000000000000000000000000000000000000000008ef2";

	private final MetaEventMapper real = new MetaEventMapper(props(null));

	private final MetaEventMapper test = new MetaEventMapper(props("TEST12345"));

	@Test
	void compraDaFixtureViraEventoDaMeta() {
		Map<String, Object> event = single(real.toRequestBody(List.of(purchase())));

		assertThat(event)
				.containsEntry("event_name", "Purchase")
				.containsEntry("event_time", 1511783346L)
				.containsEntry("event_id", "hotmart:HP16015479281022:purchase")
				.containsEntry("action_source", "website");
	}

	@Test
	void eventTimeVaiEmSegundosDescartandoOsMilissegundos() {
		ClaimedEvent withMillis = new ClaimedEvent(1, 0, "Purchase", Instant.ofEpochMilli(1511783346999L), "x",
				payload(Map.of("em", EMAIL_HASH), customData()));

		assertThat(single(real.toRequestBody(List.of(withMillis)))).containsEntry("event_time", 1511783346L);
	}

	@Test
	void userDataSaiIgualAoDoBancoSemRefazerHash() {
		Map<String, Object> event = single(real.toRequestBody(List.of(purchase())));

		assertThat(event.get("user_data")).isEqualTo(Map.of("em", EMAIL_HASH, "ph", PHONE_HASH));
	}

	@Test
	void customDataLevaValorEMoeda() {
		Map<String, Object> event = single(real.toRequestBody(List.of(purchase())));

		assertThat(event.get("custom_data")).isEqualTo(Map.of("value", new BigDecimal("1500"), "currency", "BRL"));
	}

	@Test
	void customDataSemValorNaoLevaChaveNula() {
		Map<String, Object> noValue = new HashMap<>();
		noValue.put("value", null);
		noValue.put("currency", "BRL");
		ClaimedEvent event = new ClaimedEvent(1, 0, "Purchase", Instant.EPOCH, "x", payload(Map.of(), noValue));

		assertThat(single(real.toRequestBody(List.of(event))).get("custom_data")).isEqualTo(Map.of("currency", "BRL"));
	}

	@Test
	void semCustomDataNaoMandaOCampo() {
		Map<String, Object> noCustom = new LinkedHashMap<>();
		noCustom.put("user_data", Map.of("em", EMAIL_HASH));
		ClaimedEvent event = new ClaimedEvent(1, 0, "Purchase", Instant.EPOCH, "x", noCustom);

		assertThat(single(real.toRequestBody(List.of(event)))).doesNotContainKey("custom_data");
	}

	@Test
	void semUserDataMandaMapaVazio() {
		ClaimedEvent event = new ClaimedEvent(1, 0, "Purchase", Instant.EPOCH, "x", Map.of("custom_data", customData()));

		assertThat(single(real.toRequestBody(List.of(event))).get("user_data")).isEqualTo(Map.of());
	}

	@Test
	void hashVazioOuQueNaoETextoFicaDeFora() {
		Map<String, Object> userData = new HashMap<>();
		userData.put("em", EMAIL_HASH);
		userData.put("ph", "");
		userData.put("ct", 123);
		userData.put("fn", null);
		ClaimedEvent event = new ClaimedEvent(1, 0, "Purchase", Instant.EPOCH, "x", payload(userData, customData()));

		assertThat(single(real.toRequestBody(List.of(event))).get("user_data")).isEqualTo(Map.of("em", EMAIL_HASH));
	}

	@Test
	void modoDeTesteLevaOCodigo() {
		assertThat(test.toRequestBody(List.of(purchase()))).containsEntry("test_event_code", "TEST12345");
	}

	@Test
	void envioRealNaoLevaCodigoDeTeste() {
		assertThat(real.toRequestBody(List.of(purchase()))).doesNotContainKey("test_event_code");
	}

	@Test
	void loteMantemAOrdem() {
		ClaimedEvent second = new ClaimedEvent(2, 0, "Purchase", Instant.EPOCH, "hotmart:HP2:purchase",
				payload(Map.of(), customData()));

		List<?> data = (List<?>) real.toRequestBody(List.of(purchase(), second)).get("data");

		assertThat(data).hasSize(2);
		assertThat(((Map<?, ?>) data.get(1)).get("event_id")).isEqualTo("hotmart:HP2:purchase");
	}

	@Test
	void loteVazioEErro() {
		assertThatThrownBy(() -> real.toRequestBody(List.of())).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void toStringDoEventoNaoMostraOsHashes() {
		assertThat(purchase().toString()).doesNotContain(EMAIL_HASH).contains("hotmart:HP16015479281022:purchase");
	}

	private static ClaimedEvent purchase() {
		return new ClaimedEvent(1, 0, "Purchase", Instant.ofEpochSecond(1511783346), "hotmart:HP16015479281022:purchase",
				payload(Map.of("em", EMAIL_HASH, "ph", PHONE_HASH), customData()));
	}

	private static Map<String, Object> customData() {
		return Map.of("value", new BigDecimal("1500"), "currency", "BRL");
	}

	private static Map<String, Object> payload(Map<String, ?> userData, Map<String, ?> customData) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("source", Map.of("event", "PURCHASE_APPROVED"));
		payload.put("user_data", userData);
		payload.put("custom_data", customData);
		return payload;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> single(Map<String, Object> body) {
		List<?> data = (List<?>) body.get("data");
		assertThat(data).hasSize(1);
		return (Map<String, Object>) data.get(0);
	}

	private static MetaProperties props(String testEventCode) {
		return new MetaProperties("1234567890", "TOKEN_DE_TESTE", "v26.0", testEventCode);
	}

}
