package ru.example.table_edit_service;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration;
import ru.example.table_edit_service.config.AppProperties;

@SpringBootApplication(exclude = {OAuth2AuthorizationServerAutoConfiguration.class,
		OAuth2AuthorizationServerJwtAutoConfiguration.class})
@EnableConfigurationProperties(AppProperties.class)
public class TableEditServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(TableEditServiceApplication.class, args);
	}

}
