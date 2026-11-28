package br.com.jrweb.conversionhub.source;

/**
 * O corpo do webhook não é um evento legível (JSON quebrado, sem
 * identificador). Vira 400. A mensagem nunca leva o corpo: ele pode ter
 * dado pessoal.
 */
public class InvalidPayloadException extends RuntimeException {

	public InvalidPayloadException(String message) {
		super(message);
	}

	public InvalidPayloadException(String message, Throwable cause) {
		super(message, cause);
	}

}
