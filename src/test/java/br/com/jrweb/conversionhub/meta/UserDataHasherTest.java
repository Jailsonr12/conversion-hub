package br.com.jrweb.conversionhub.meta;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.jrweb.conversionhub.event.UserData;

/** T3: normalização e hash nas regras da Meta. */
class UserDataHasherTest {

	// sha256("maria@gmail.com") e sha256("5551999998888"), calculados com sha256sum.
	private static final String HASH_MARIA = "8ff54eeab415dc1a98c472d605195268015352a8b462ab174fe2525b1460e9d6";
	private static final String HASH_PHONE = "197aea5afeb32a160df2f4b29b74fa4c898a51d003bb7b47368988b188e98ef2";

	private final UserDataHasher hasher = new UserDataHasher();

	@Test
	void emailComEspacoEMaiusculaDaOMesmoHashQueOLimpo() {
		Map<String, String> result = hasher.hash(onlyEmail("  Maria@Gmail.com "));

		assertThat(result).containsEntry("em", HASH_MARIA);
	}

	@Test
	void telefoneFormatadoGanhaODdi55() {
		Map<String, String> result = hasher.hash(onlyPhone("(51) 99999-8888"));

		assertThat(result).containsEntry("ph", HASH_PHONE);
	}

	@ParameterizedTest
	@CsvSource({
			"'(51) 99999-8888', 5551999998888",
			"'51999998888',     5551999998888",
			"'+55 51 99999-8888', 5551999998888",
			"'(51) 3333-4444',  555133334444",
			// Achado do PIT: telefone fixo já com DDI (12 dígitos) não era testado.
			"'+55 (51) 3333-4444', 555133334444"
	})
	void telefoneSaiSoComDigitosEComDdi(String input, String expected) {
		assertThat(UserDataHasher.normalizePhone(input)).isEqualTo(expected);
	}

	@ParameterizedTest
	@ValueSource(strings = { "99999-8888", "123", "1 800 555 0100 99" })
	void telefoneSemDddOuEstranhoEDescartado(String input) {
		assertThat(UserDataHasher.normalizePhone(input)).isNull();
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "   " })
	void campoVazioOuNuloNaoEntraNoResultado(String empty) {
		UserData data = new UserData(empty, empty, empty, empty, empty, empty, empty, empty);

		assertThat(hasher.hash(data)).isEmpty();
	}

	@Test
	void nuncaMandaOHashDeTextoVazio() {
		String hashOfEmpty = UserDataHasher.sha256("");

		UserData pontuacaoSo = new UserData("sem-arroba", "12", "...", "!!", "", "X", "123", "Brasil");

		assertThat(hasher.hash(pontuacaoSo)).doesNotContainValue(hashOfEmpty).isEmpty();
	}

	@Test
	void todosOsCamposNormalizados() {
		UserData data = new UserData("  Maria@Gmail.com ", "(51) 99999-8888", " Maria ", "Silva-Souza.",
				"Porto Alegre", "RS", "90000-000", "BR");

		Map<String, String> result = hasher.hash(data);

		assertThat(result.keySet()).containsExactly("em", "ph", "fn", "ln", "ct", "st", "zp", "country");
		assertThat(result.get("fn")).isEqualTo(UserDataHasher.sha256("maria"));
		assertThat(result.get("ln")).isEqualTo(UserDataHasher.sha256("silvasouza"));
		assertThat(result.get("ct")).isEqualTo(UserDataHasher.sha256("portoalegre"));
		assertThat(result.get("st")).isEqualTo(UserDataHasher.sha256("rs"));
		assertThat(result.get("zp")).isEqualTo(UserDataHasher.sha256("90000000"));
		assertThat(result.get("country")).isEqualTo(UserDataHasher.sha256("br"));
	}

	@Test
	void hashEHexMinusculoDe64Caracteres() {
		assertThat(hasher.hash(onlyEmail("maria@gmail.com")).get("em")).matches("[0-9a-f]{64}");
	}

	@Test
	void toStringDoUserDataNaoMostraDadoPessoal() {
		assertThat(onlyEmail("maria@gmail.com").toString()).doesNotContain("maria");
	}

	private static UserData onlyEmail(String email) {
		return new UserData(email, null, null, null, null, null, null, null);
	}

	private static UserData onlyPhone(String phone) {
		return new UserData(null, phone, null, null, null, null, null, null);
	}

}
