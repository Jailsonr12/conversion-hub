package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import br.com.jrweb.conversionhub.meta.MetaSendResult.Status;
import tools.jackson.databind.json.JsonMapper;

/** J3: a tabela de aceite do plano, com as respostas reais do J0. */
class MetaResponseClassifierTest {

	// Respostas copiadas do J0 (estudo-integracoes.md).
	static final String OK = "{\"events_received\":1,\"messages\":[],\"fbtrace_id\":\"ASypkXKPufFqZdMmvyQeddY\"}";

	static final String MISSING_EVENT_NAME = """
			{"error":{"message":"Invalid parameter","type":"OAuthException","code":100,"error_subcode":2804019,\
			"is_transient":false,"error_user_title":"Erro de parâmetro da API do lado do servidor",\
			"error_user_msg":"The parameter $['data'][0]['event_name'] is required.","fbtrace_id":"A3DD3H5GIk2GE-Q1WRIuowP"}}""";

	static final String TOO_OLD = """
			{"error":{"message":"Invalid parameter","type":"OAuthException","code":100,"error_subcode":2804003,\
			"is_transient":false,"error_user_title":"Registro de data e hora do evento muito antigo",\
			"error_user_msg":"O registro de data e hora deste evento é muito no passado.","fbtrace_id":"A9VK8ge26FX-To5t3ZI3Ci8"}}""";

	static final String BAD_TOKEN = """
			{"error":{"message":"Malformed access token","type":"OAuthException","code":190,"fbtrace_id":"AOvrjsS6SFcVFGak0hfw32T"}}""";

	private final MetaResponseClassifier classifier = new MetaResponseClassifier(JsonMapper.builder().build());

	@Test
	void sucessoDoJ0EOkComOsEventosRecebidos() {
		MetaSendResult result = classifier.classify(200, OK);

		assertThat(result).isEqualTo(new MetaSendResult(Status.OK, 1, null));
	}

	@ParameterizedTest(name = "HTTP {0} → {1}")
	@CsvSource({ "199, EVENT_ERROR", "200, OK", "299, OK", "300, EVENT_ERROR" })
	void soAFaixa2xxESucesso(int http, Status expected) {
		assertThat(classifier.classify(http, OK).status()).isEqualTo(expected);
	}

	@Test
	void sucessoSemEventsReceivedContaZero() {
		assertThat(classifier.classify(200, "{}").eventsReceived()).isZero();
	}

	@Test
	void eventoSemNomeEErroDoEventoComOsCodigosParaInvestigar() {
		MetaSendResult result = classifier.classify(400, MISSING_EVENT_NAME);

		assertThat(result.status()).isEqualTo(Status.EVENT_ERROR);
		assertThat(result.error()).isEqualTo("HTTP 400 code=100 subcode=2804019 transient=false "
				+ "fbtrace=A3DD3H5GIk2GE-Q1WRIuowP: The parameter $['data'][0]['event_name'] is required.");
	}

	@Test
	void eventoVelhoEErroDoEvento() {
		MetaSendResult result = classifier.classify(400, TOO_OLD);

		assertThat(result.status()).isEqualTo(Status.EVENT_ERROR);
		assertThat(result.error()).contains("subcode=2804003").contains("muito no passado");
	}

	@Test
	void tokenInvalidoECredencial() {
		MetaSendResult result = classifier.classify(401, BAD_TOKEN);

		assertThat(result.status()).isEqualTo(Status.CREDENTIAL);
		assertThat(result.error()).isEqualTo("HTTP 401 code=190 fbtrace=AOvrjsS6SFcVFGak0hfw32T: Malformed access token");
	}

	@ParameterizedTest(name = "HTTP {0}, code {1} → {2}")
	@CsvSource({
			// credencial e permissão: não é culpa do evento
			"400, 190, CREDENTIAL",
			"400, 102, CREDENTIAL",
			"400, 10, CREDENTIAL",
			"400, 200, CREDENTIAL",
			"400, 299, CREDENTIAL",
			"403, 100, CREDENTIAL",
			// limites de uso: passam sozinhos
			"400, 4, TRANSIENT",
			"400, 17, TRANSIENT",
			"400, 32, TRANSIENT",
			"400, 613, TRANSIENT",
			"429, 100, TRANSIENT",
			"500, 1, TRANSIENT",
			"503, 2, TRANSIENT",
			// fora das faixas: erro do evento
			"400, 100, EVENT_ERROR",
			"400, 199, EVENT_ERROR",
			"400, 300, EVENT_ERROR",
			"404, 803, EVENT_ERROR",
			"499, 100, EVENT_ERROR",
	})
	void codigosDaGraphApi(int http, int code, Status expected) {
		String body = "{\"error\":{\"message\":\"x\",\"code\":" + code + "}}";

		assertThat(classifier.classify(http, body).status()).isEqualTo(expected);
	}

	@Test
	void metaDizendoQueETransitorioETransitorio() {
		String body = "{\"error\":{\"message\":\"x\",\"code\":2,\"is_transient\":true}}";

		assertThat(classifier.classify(400, body).status()).isEqualTo(Status.TRANSIENT);
	}

	@Test
	void paginaHtmlComErro502ETransitoria() {
		MetaSendResult result = classifier.classify(502, "<html>Bad Gateway</html>");

		assertThat(result.status()).isEqualTo(Status.TRANSIENT);
		assertThat(result.error()).isEqualTo("HTTP 502");
	}

	@Test
	void corpoVazioComErro400EErroDoEvento() {
		assertThat(classifier.classify(400, "").status()).isEqualTo(Status.EVENT_ERROR);
		assertThat(classifier.classify(400, null).status()).isEqualTo(Status.EVENT_ERROR);
	}

	@Test
	void semMensagemParaHumanosUsaAMensagemTecnica() {
		String body = "{\"error\":{\"message\":\"Unsupported post request\",\"code\":100}}";

		assertThat(classifier.classify(400, body).error()).endsWith(": Unsupported post request");
	}

	@Test
	void erroSemNenhumaMensagemNaoTerminaComDoisPontos() {
		assertThat(classifier.classify(400, "{\"error\":{\"code\":100}}").error()).isEqualTo("HTTP 400 code=100");
	}

	@Test
	void resumoGrandeECortadoNoLimite() {
		String body = "{\"error\":{\"code\":100,\"error_user_msg\":\"" + "x".repeat(2000) + "\"}}";

		assertThat(classifier.classify(400, body).error()).hasSize(MetaResponseClassifier.MAX_ERROR_LENGTH);
	}

	@Test
	void resumoNoLimiteExatoNaoECortado() {
		// "HTTP 400 code=100: " tem 19 caracteres.
		String body = "{\"error\":{\"code\":100,\"error_user_msg\":\"" + "x".repeat(481) + "\"}}";

		assertThat(classifier.classify(400, body).error()).hasSize(500).endsWith("x");
	}

	@Test
	void semRespostaETransitorioSoComOTipoDaFalha() {
		MetaSendResult result = MetaResponseClassifier.noResponse(new ConnectException("detalhe interno"));

		assertThat(result.status()).isEqualTo(Status.TRANSIENT);
		assertThat(result.error()).isEqualTo("sem resposta da Meta: ConnectException");
	}

}
