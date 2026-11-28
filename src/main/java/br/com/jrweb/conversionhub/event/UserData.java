package br.com.jrweb.conversionhub.event;

/**
 * Dados do comprador como chegaram da origem, ainda sem normalizar e sem
 * hash. Vive só em memória: nunca gravar nem logar (LGPD).
 *
 * @param phone telefone completo como texto livre (DDD + número, com ou sem DDI)
 */
public record UserData(
		String email,
		String phone,
		String firstName,
		String lastName,
		String city,
		String state,
		String zip,
		String country) {

	@Override
	public String toString() {
		return "UserData[***]";
	}

}
