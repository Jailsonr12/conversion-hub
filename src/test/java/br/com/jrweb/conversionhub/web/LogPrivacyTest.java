package br.com.jrweb.conversionhub.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import br.com.jrweb.conversionhub.TestcontainersConfiguration;

/**
 * T7: passa por todos os caminhos do endpoint (200, 200 cópia, SKIPPED, 401,
 * 400, 404 e o aviso da D7) e confere que o log inteiro — o nosso e o do
 * Spring — não tem dado pessoal nem segredo.
 */
@ExtendWith(OutputCaptureExtension.class)
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class LogPrivacyTest {

	private static final String HOTTOK = "HOTTOK_DE_TESTE";

	/** Tudo o que identifica uma pessoa ou é segredo, nas fixtures e nos corpos abaixo. */
	private static final List<String> FORBIDDEN = List.of(
			"comprador.teste@example.com",
			"999998888",
			"Comprador",
			"00000000000",
			"Rua Teste",
			"90000000",
			"203.0.113.10",
			"Produtor Teste",
			"Afiliado Teste",
			"vaza@example.com",
			HOTTOK,
			"TOKEN_DE_TESTE");

	@Autowired
	private MockMvc mvc;

	@Test
	void nenhumCaminhoDoEndpointLogaDadoPessoalOuSegredo(CapturedOutput output) throws Exception {
		byte[] approved = fixture("purchase-approved.json");

		// 200, depois 200 como cópia
		mvc.perform(hotmart(approved).header("X-Hotmart-Hottok", HOTTOK)).andExpect(status().isOk());
		mvc.perform(hotmart(approved).header("X-Hotmart-Hottok", HOTTOK)).andExpect(status().isOk());
		// 200 SKIPPED
		mvc.perform(hotmart(fixture("purchase-refunded.json")).header("X-Hotmart-Hottok", HOTTOK))
				.andExpect(status().isOk());
		mvc.perform(hotmart(fixture("club-first-access.json")).header("X-Hotmart-Hottok", HOTTOK))
				.andExpect(status().isOk());
		// 401: hottok errado e sem header
		mvc.perform(hotmart(approved).header("X-Hotmart-Hottok", "errado")).andExpect(status().isUnauthorized());
		mvc.perform(hotmart(approved)).andExpect(status().isUnauthorized());
		// 400: JSON quebrado que carrega um e-mail
		mvc.perform(hotmart("{\"event\": \"PURCHASE_APPROVED\", \"email\": \"vaza@example.com\""
				.getBytes(StandardCharsets.UTF_8)).header("X-Hotmart-Hottok", HOTTOK))
				.andExpect(status().isBadRequest());
		// 404
		mvc.perform(post("/webhooks/nao-existe").contentType(MediaType.APPLICATION_JSON).content(approved)
				.header("X-Hotmart-Hottok", HOTTOK)).andExpect(status().isNotFound());
		// D7: compra sem e-mail e sem telefone gera WARN
		byte[] noContact = replace(replace(fixture("purchase-approved.json"), "comprador.teste@example.com", ""),
				"999998888", "");
		mvc.perform(hotmart(replace(noContact, "HP16015479281022", "HP_SEM_CONTATO"))
				.header("X-Hotmart-Hottok", HOTTOK)).andExpect(status().isOk());

		String log = output.getAll();

		// Os caminhos foram mesmo logados...
		assertThat(log)
				.contains("webhook hotmart gravado")
				.contains("recebido=2x")
				.contains("status=SKIPPED")
				.contains("autenticação falhou")
				.contains("webhook recusado")
				.contains("sem e-mail e sem telefone");
		// ...e nenhum deles levou dado pessoal ou segredo.
		for (String forbidden : FORBIDDEN) {
			assertThat(log).as("o log não pode conter \"%s\"", forbidden).doesNotContain(forbidden);
		}
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder hotmart(byte[] body) {
		return post("/webhooks/hotmart").contentType(MediaType.APPLICATION_JSON).content(body);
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
