package com.strims.samples.petstore;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A pet store, to show what strims-openapi generates.
 *
 * <p>This Javadoc becomes the API description. Run the application and open
 * <a href="http://localhost:8080/openapi.yaml">/openapi.yaml</a>.
 */
@SpringBootApplication
public class PetstoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(PetstoreApplication.class, args);
    }
}
