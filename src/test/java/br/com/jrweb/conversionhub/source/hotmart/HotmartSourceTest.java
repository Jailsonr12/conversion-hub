package br.com.jrweb.conversionhub.source.hotmart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;

import br.com.jrweb.conversionhub.config.HotmartProperties;
import br.com.jrweb.conversionhub.event.CanonicalEvent;
import br.com.jrweb.conversionhub.source.InvalidPayloadException;
import tools.jackson.databind.json.JsonMapper;

/** T4: autenticação e tradução do webhook da Hotmart para o evento padrão. */
@ExtendWith(OutputCaptureExtension.class)
class HotmartSourceTest {

	private static final String TRANSACTION = "HP16015479281022";

	private static final String FAKE_EMAIL = "comprador.teste@example.com";

	private static final String FAKE_PHONE = "999998888";

	private final JsonMapper mapper = JsonMapper.builder().build();

	private final HotmartSource source = new HotmartSource(new HotmartProperties("HOTTOK_DE_TESTE"), mapper);

	// ---------- authenticate ----------

	@Test
	void hottokCertoAutentica() {
		assertThat(source.authenticate(headers("HOTTOK_DE_TESTE"), new byte[0])).isTrue();
	}

	@Test
	void headerEmMinusculasTambemAutentica() {
		HttpHeaders headers = new HttpHeaders();
		headers.add("x-hotmart-hottok", "HOTTOK_DE_TESTE");

		assertThat(source.authenticate(headers, new byte[0])).isTrue();
	}

	@Test
	void hottokErradoNaoAutentica() {
		assertThat(source.authenticate(headers("HOTTOK_DE_TESTX"), new byte[0])).isFalse();
		assertThat(source.authenticate(headers("HOTTOK_DE_TESTE_E_MAIS"), new byte[0])).isFalse();
	}

	@Test
	void semHeaderNaoAutentica() {
		assertThat(source.authenticate(new HttpHeaders(), new byte[0])).isFalse();
	}

	@Test
	void hottokSoNoCorpoNaoAutentica() throws IOException {
		// A Hotmart manda o hottok também no corpo, mas só o header vale.
		assertThat(source.authenticate(new HttpHeaders(), fixture("purchase-approved.json"))).isFalse();
	}

	// ---------- toEvent ----------

	@Test
	void compraAprovadaViraPurchaseParaAMeta() throws IOException {
		CanonicalEvent event = source.toEvent(fixture("purchase-approved.json"));

		assertThat(event.source()).isEqualTo("HOTMART");
		assertThat(event.sourceEventKey()).isEqualTo(TRANSACTION + ":PURCHASE_APPROVED");
		assertThat(event.externalEventId()).isEqualTo("hotmart:" + TRANSACTION + ":purchase");
		assertThat(event.eventName()).isEqualTo("Purchase");
		assertThat(event.sendToMeta()).isTrue();
		assertThat(event.eventTime().getEpochSecond()).isEqualTo(1511783346L);
		assertThat(event.value()).isEqualByComparingTo(new BigDecimal("1500"));
		assertThat(event.currency()).isEqualTo("BRL");
		assertThat(event.userData().email()).isEqualTo(FAKE_EMAIL);
		assertThat(event.userData().phone()).isEqualTo("51" + FAKE_PHONE);
		assertThat(event.userData().city()).isEqualTo("Porto Alegre");
		// Achados do PIT: sem estas linhas, trocar state/zip/country por null passava.
		assertThat(event.userData().state()).isEqualTo("RS");
		assertThat(event.userData().zip()).isEqualTo("90000000");
		assertThat(event.userData().country()).isEqualTo("BR");
	}

	@Test
	void payloadGravavelNaoTemDadoPessoalNemHottok() throws IOException {
		CanonicalEvent event = source.toEvent(fixture("purchase-approved.json"));

		String payload = mapper.writeValueAsString(event.sanitizedPayload());

		assertThat(payload)
				.contains(TRANSACTION)
				.contains("\"price\":{\"value\":1500,\"currency\":\"BRL\"}")
				.doesNotContain(FAKE_EMAIL)
				.doesNotContain(FAKE_PHONE)
				.doesNotContain("Comprador")
				.doesNotContain("00000000000")
				.doesNotContain("HOTTOK_DE_TESTE")
				.doesNotContain("Produtor Teste")
				.doesNotContain("Afiliado Teste");
	}

	@Test
	void payloadGuardaOProdutoParaContarReembolsos() throws IOException {
		CanonicalEvent event = source.toEvent(fixture("purchase-refunded.json"));

		assertThat(event.sanitizedPayload()).containsKey("product");
	}

	@Test
	void reembolsoEGravadoMasNaoVaiParaAMeta() throws IOException {
		CanonicalEvent event = source.toEvent(fixture("purchase-refunded.json"));

		assertThat(event.sendToMeta()).isFalse();
		assertThat(event.eventName()).isEqualTo("PURCHASE_REFUNDED");
		assertThat(event.sourceEventKey()).endsWith(":PURCHASE_REFUNDED");
		// Achado do PIT: o externalEventId do evento SKIPPED não era conferido.
		assertThat(event.externalEventId()).isEqualTo("hotmart:" + TRANSACTION + ":PURCHASE_REFUNDED");
	}

	@Test
	void eventoSemCompraUsaOIdDoEnvelopeComoChave() throws IOException {
		byte[] body = fixture("club-first-access.json");
		String envelopeId = mapper.readTree(body).get("id").asString();

		CanonicalEvent event = source.toEvent(body);

		assertThat(event.sourceEventKey()).isEqualTo(envelopeId);
		assertThat(event.sendToMeta()).isFalse();
		assertThat(event.userData()).isNull();
	}

	@Test
	void eventoDesconhecidoEGravadoSemIrParaAMeta() throws IOException {
		byte[] body = replace(fixture("purchase-approved.json"), "\"PURCHASE_APPROVED\"", "\"PURCHASE_XYZ\"");

		CanonicalEvent event = source.toEvent(body);

		assertThat(event.sendToMeta()).isFalse();
		assertThat(event.eventName()).isEqualTo("PURCHASE_XYZ");
	}

	@Test
	void jsonQuebradoEInvalidoSemRepetirOCorpo() {
		byte[] body = "{\"event\": \"PURCHASE_APPROVED\", \"email\": \"vaza@example.com\"".getBytes(StandardCharsets.UTF_8);

		assertThatThrownBy(() -> source.toEvent(body))
				.isInstanceOf(InvalidPayloadException.class)
				.message().doesNotContain("vaza@example.com");
	}

	@Test
	void semEventEInvalido() {
		byte[] body = "{\"id\": \"abc\"}".getBytes(StandardCharsets.UTF_8);

		assertThatThrownBy(() -> source.toEvent(body)).isInstanceOf(InvalidPayloadException.class);
	}

	@Test
	void compradorSemTelefoneFicaComTelefoneNulo() throws IOException {
		// Achado do PIT: devolver "" no lugar de null passava.
		byte[] body = replace(fixture("purchase-approved.json"), "\"" + FAKE_PHONE + "\"", "\"\"");

		assertThat(source.toEvent(body).userData().phone()).isNull();
	}

	@Test
	void telefoneSemDddVaiSoComONumero() throws IOException {
		// Achado do PIT: o caminho "sem DDD" nunca era exercitado.
		byte[] body = replace(fixture("purchase-approved.json"), "\"checkout_phone_code\": \"51\"",
				"\"checkout_phone_code\": \"\"");

		assertThat(source.toEvent(body).userData().phone()).isEqualTo(FAKE_PHONE);
	}

	// ---------- D7: aviso de campo sumido ----------

	@Test
	void compraSemEmailESemTelefoneGeraAvisoSemDadoPessoal(CapturedOutput output) throws IOException {
		byte[] body = replace(replace(fixture("purchase-approved.json"), FAKE_EMAIL, ""), FAKE_PHONE, "");

		source.toEvent(body);

		assertThat(output.getOut())
				.contains("WARN")
				.contains("sem e-mail e sem telefone")
				.contains(TRANSACTION + ":PURCHASE_APPROVED")
				.doesNotContain("Comprador")
				.doesNotContain("Porto Alegre");
	}

	@Test
	void compraComEmailNaoGeraAviso(CapturedOutput output) throws IOException {
		source.toEvent(fixture("purchase-approved.json"));

		assertThat(output.getOut()).doesNotContain("sem e-mail e sem telefone");
	}

	// ---------- helpers ----------

	private static HttpHeaders headers(String hottok) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HotmartSource.HOTTOK_HEADER, hottok);
		return headers;
	}

	private byte[] fixture(String name) throws IOException {
		try (InputStream in = getClass().getResourceAsStream("/fixtures/hotmart/" + name)) {
			return in.readAllBytes();
		}
	}

	private static byte[] replace(byte[] body, String from, String to) {
		return new String(body, StandardCharsets.UTF_8).replace(from, to).getBytes(StandardCharsets.UTF_8);
	}

}
