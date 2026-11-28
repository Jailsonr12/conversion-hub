package br.com.jrweb.conversionhub.meta;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import br.com.jrweb.conversionhub.event.UserData;

/**
 * Normaliza e faz SHA-256 dos dados do comprador, nas regras da Meta
 * (docs/regras-do-jogo.md, 5a). O hash compara letra por letra: sem a
 * normalização, o match falha.
 *
 * <p>Campo vazio, nulo ou inválido não entra no resultado. Nunca se manda
 * o hash de "", que bateria com qualquer um que também mandou vazio.
 */
@Component
public class UserDataHasher {

	private static final String BRAZIL_DDI = "55";

	/**
	 * @return mapa com as chaves do {@code user_data} da CAPI
	 *         ({@code em, ph, fn, ln, ct, st, zp, country}) e o hash em hex
	 *         minúsculo; só os campos válidos.
	 */
	public Map<String, String> hash(UserData data) {
		Map<String, String> result = new LinkedHashMap<>();
		put(result, "em", normalizeEmail(data.email()));
		put(result, "ph", normalizePhone(data.phone()));
		put(result, "fn", normalizeName(data.firstName()));
		put(result, "ln", normalizeName(data.lastName()));
		put(result, "ct", normalizeCity(data.city()));
		put(result, "st", normalizeState(data.state()));
		put(result, "zp", normalizeZip(data.zip()));
		put(result, "country", normalizeCountry(data.country()));
		return Collections.unmodifiableMap(result);
	}

	/** trim + minúsculas. Sem "@" não é e-mail. */
	static String normalizeEmail(String email) {
		if (isBlank(email)) {
			return null;
		}
		String normalized = email.strip().toLowerCase(Locale.ROOT);
		return normalized.contains("@") ? normalized : null;
	}

	/**
	 * Só dígitos, com DDI. 10 ou 11 dígitos = DDD + número brasileiro:
	 * acrescenta o 55. 12 ou 13 começando com 55 = já tem DDI. O resto é
	 * descartado: sem DDD não dá para saber o número certo.
	 */
	static String normalizePhone(String phone) {
		if (isBlank(phone)) {
			return null;
		}
		String digits = phone.replaceAll("\\D", "");
		if (digits.length() == 10 || digits.length() == 11) {
			return BRAZIL_DDI + digits;
		}
		if ((digits.length() == 12 || digits.length() == 13) && digits.startsWith(BRAZIL_DDI)) {
			return digits;
		}
		return null;
	}

	/** Minúsculas, sem pontuação. Acentos ficam (UTF-8). */
	static String normalizeName(String name) {
		if (isBlank(name)) {
			return null;
		}
		String normalized = name.strip().toLowerCase(Locale.ROOT).replaceAll("\\p{Punct}", "");
		return normalized.isBlank() ? null : normalized;
	}

	/** Minúsculas, sem espaços nem pontuação. */
	static String normalizeCity(String city) {
		String name = normalizeName(city);
		return name == null ? null : name.replaceAll("\\s", "");
	}

	/** Sigla de 2 letras, minúscula. */
	static String normalizeState(String state) {
		if (isBlank(state)) {
			return null;
		}
		String normalized = state.strip().toLowerCase(Locale.ROOT);
		return normalized.matches("[a-z]{2}") ? normalized : null;
	}

	/** Só dígitos. CEP tem 8. */
	static String normalizeZip(String zip) {
		if (isBlank(zip)) {
			return null;
		}
		String digits = zip.replaceAll("\\D", "");
		return digits.length() == 8 ? digits : null;
	}

	/** ISO-2, minúsculo. */
	static String normalizeCountry(String country) {
		return normalizeState(country);
	}

	static String sha256(String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 é obrigatório em toda JVM", e);
		}
	}

	private static void put(Map<String, String> result, String key, String normalized) {
		if (normalized != null) {
			result.put(key, sha256(normalized));
		}
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

}
