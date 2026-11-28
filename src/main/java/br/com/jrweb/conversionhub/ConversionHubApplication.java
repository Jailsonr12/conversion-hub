package br.com.jrweb.conversionhub;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ConversionHubApplication {

	public static void main(String[] args) {
		SpringApplication.run(ConversionHubApplication.class, args);
	}

}
