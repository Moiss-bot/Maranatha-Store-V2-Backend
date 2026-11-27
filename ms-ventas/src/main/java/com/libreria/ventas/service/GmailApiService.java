
package com.libreria.ventas.service;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.RestClientResponseException;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;

@Service
public class GmailApiService {

    private static final Logger log =
            LoggerFactory.getLogger(GmailApiService.class);

    @Value("${gmail.client-id:}")
    private String clientId;

    @Value("${gmail.client-secret:}")
    private String clientSecret;

    @Value("${gmail.refresh-token:}")
    private String refreshToken;

    @Value("${gmail.from:}")
    private String remitente;

    private final RestTemplate restTemplate;

    public GmailApiService() {
        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();

        factory.setConnectTimeout(10000);
        factory.setReadTimeout(30000);

        this.restTemplate = new RestTemplate(factory);
    }

    public boolean configurado() {
        return !clientId.isBlank()
                && !clientSecret.isBlank()
                && !refreshToken.isBlank()
                && !remitente.isBlank();
    }

    private String obtenerAccessToken() {

        String url = "https://oauth2.googleapis.com/token";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(
                MediaType.APPLICATION_FORM_URLENCODED
        );

        MultiValueMap<String, String> body =
                new LinkedMultiValueMap<>();

        body.add("client_id", clientId);
        body.add("client_secret", clientSecret);
        body.add("refresh_token", refreshToken);
        body.add("grant_type", "refresh_token");

        HttpEntity<MultiValueMap<String, String>> request =
                new HttpEntity<>(body, headers);

        try {
            ResponseEntity<Map> response =
                    restTemplate.postForEntity(
                            url,
                            request,
                            Map.class
                    );

            Map<?, ?> resultado = response.getBody();

            if (resultado == null
                    || !(resultado.get("access_token")
                    instanceof String token)
                    || token.isBlank()) {

                throw new IllegalStateException(
                        "Google no devolvió un access token"
                );
            }

            return token;

        } catch (RestClientResponseException e) {

            log.error(
                    "Error al renovar token de Gmail. HTTP {}",
                    e.getStatusCode().value()
            );

            throw new IllegalStateException(
                    "No se pudo renovar la autorización de Gmail"
            );
        }
    }

    public void enviarComprobante(
            Long id,
            String correo,
            byte[] pdf
    ) throws Exception {

        if (!configurado()) {
            throw new IllegalStateException(
                    "Gmail API no configurada"
            );
        }

        String accessToken = obtenerAccessToken();

        Session session =
                Session.getInstance(new Properties());

        MimeMessage mensaje = new MimeMessage(session);

        MimeMessageHelper helper =
                new MimeMessageHelper(
                        mensaje,
                        true,
                        "UTF-8"
                );

        helper.setFrom(remitente);
        helper.setTo(correo);

        helper.setSubject(
                "Comprobante Maranatha Store"
        );

        helper.setText(
                "Gracias por su compra. "
                        + "Adjuntamos su comprobante en PDF."
        );

        helper.addAttachment(
                "comprobante-" + id + ".pdf",
                new ByteArrayResource(pdf),
                "application/pdf"
        );

        mensaje.saveChanges();

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        mensaje.writeTo(output);

        String raw = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(output.toByteArray());

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);

        HttpEntity<Map<String, String>> request =
                new HttpEntity<>(
                        Map.of("raw", raw),
                        headers
                );

        String url =
                "https://gmail.googleapis.com/gmail/v1/users/me/messages/send";

        try {

            restTemplate.postForEntity(
                    url,
                    request,
                    Map.class
            );

            log.info(
                    "Comprobante de venta {} enviado mediante Gmail API",
                    id
            );

        } catch (RestClientResponseException e) {

            log.error(
                    "Gmail API rechazó el envío de la venta {}. HTTP {}",
                    id,
                    e.getStatusCode().value()
            );

            throw new IllegalStateException(
                    "Gmail API rechazó el envío"
            );
        }
    }
}
