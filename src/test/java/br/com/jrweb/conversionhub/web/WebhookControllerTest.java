package br.com.jrweb.conversionhub.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;

/** T6: os casos da tabela de aceite do plano, de ponta a ponta até o banco. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WebhookControllerTest {

	private static final String HOTTOK = "HOTTOK_DE_TESTE";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void cleanTable() {
		jdbc.update("DELETE FROM inbound_event");
	}

	@Test
	void semHeaderResponde401ENaoGrava() throws Exception {
		mvc.perform(webhook("hotmart", fixture("purchase-approved.json"))).andExpect(status().isUnauthorized());

		assertThat(rows()).isZero();
	}

	@Test
	void hottokErradoResponde401ENaoGrava() throws Exception {
		mvc.perform(webhook("hotmart", fixture("purchase-approved.json")).header("X-Hotmart-Hottok", "errado"))
				.andExpect(status().isUnauthorized());

		assertThat(rows()).isZero();
	}

	@Test
	void compraAprovadaResponde200EFicaPendente() throws Exception {
		mvc.perform(hotmart(fixture("purchase-approved.json"))).andExpect(status().isOk());

		assertThat(rows()).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT status FROM inbound_event", String.class)).isEqualTo("PENDING");
	}

	@Test
	void mesmaCompraDeNovoResponde200ESomaOContador() throws Exception {
		mvc.perform(hotmart(fixture("purchase-approved.json"))).andExpect(status().isOk());
		mvc.perform(hotmart(fixture("purchase-approved.json"))).andExpect(status().isOk());

		assertThat(rows()).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT received_count FROM inbound_event", Integer.class)).isEqualTo(2);
	}

	@Test
	void reembolsoResponde200EFicaSkipped() throws Exception {
		mvc.perform(hotmart(fixture("purchase-refunded.json"))).andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT status FROM inbound_event", String.class)).isEqualTo("SKIPPED");
	}

	@Test
	void eventoDesconhecidoResponde200EFicaSkipped() throws Exception {
		byte[] body = replace(fixture("purchase-approved.json"), "\"PURCHASE_APPROVED\"", "\"PURCHASE_XYZ\"");

		mvc.perform(hotmart(body)).andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT status FROM inbound_event", String.class)).isEqualTo("SKIPPED");
	}

	@Test
	void jsonQuebradoResponde400ENaoGrava() throws Exception {
		mvc.perform(hotmart("{\"event\": ".getBytes(StandardCharsets.UTF_8))).andExpect(status().isBadRequest());

		assertThat(rows()).isZero();
	}

	@Test
	void corpoVazioResponde400ENaoGrava() throws Exception {
		mvc.perform(hotmart(new byte[0])).andExpect(status().isBadRequest());

		assertThat(rows()).isZero();
	}

	@Test
	void plataformaDesconhecidaResponde404ENaoGrava() throws Exception {
		mvc.perform(webhook("nao-existe", fixture("purchase-approved.json")).header("X-Hotmart-Hottok", HOTTOK))
				.andExpect(status().isNotFound());

		assertThat(rows()).isZero();
	}

	@Test
	void bancoNaoGuardaDadoPessoalAbertoNemHottok() throws Exception {
		mvc.perform(hotmart(fixture("purchase-approved.json"))).andExpect(status().isOk());

		String payload = jdbc.queryForObject("SELECT payload::text FROM inbound_event", String.class);
		assertThat(payload)
				.contains("\"em\"")
				.doesNotContain("comprador.teste@example.com")
				.doesNotContain("999998888")
				.doesNotContain("Comprador")
				.doesNotContain(HOTTOK);
	}

	private MockHttpServletRequestBuilder hotmart(byte[] body) {
		return webhook("hotmart", body).header("X-Hotmart-Hottok", HOTTOK);
	}

	private static MockHttpServletRequestBuilder webhook(String source, byte[] body) {
		return post("/webhooks/" + source).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private int rows() {
		return jdbc.queryForObject("SELECT count(*) FROM inbound_event", Integer.class);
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
