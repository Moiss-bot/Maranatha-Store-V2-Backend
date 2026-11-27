
package com.libreria.ventas.controller;

import com.libreria.ventas.service.GmailApiService;
import com.libreria.ventas.service.VentaService;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;

@RestController
@RequestMapping("/ventas")
public class EnvioComprobanteController {

 private static final Logger log =
         LoggerFactory.getLogger(
                 EnvioComprobanteController.class
         );

 private final JdbcTemplate jdbc;
 private final VentaService ventas;
 private final GmailApiService gmail;

 @Value("${comprobantes.public-base-url:http://localhost:8080}")
 private String publicBase;

 public EnvioComprobanteController(
         VentaService ventas,
         GmailApiService gmail,
         JdbcTemplate jdbc
 ) {
  this.ventas = ventas;
  this.gmail = gmail;
  this.jdbc = jdbc;
 }

 private boolean pdfValido(byte[] pdf) {

  return pdf.length >= 5
          && pdf.length <= 8 * 1024 * 1024
          && pdf[0] == 37
          && pdf[1] == 80
          && pdf[2] == 68
          && pdf[3] == 70
          && pdf[4] == 45;
 }

 @PostMapping(
         value = "/{id}/enlace",
         consumes = "multipart/form-data"
 )
 public Map<String, String> enlace(
         @PathVariable Long id,
         @RequestParam MultipartFile archivo
 ) throws IOException {

  ventas.obtenerVenta(id);

  byte[] pdf = archivo.getBytes();

  if (!pdfValido(pdf)) {
   throw new ResponseStatusException(
           HttpStatus.BAD_REQUEST,
           "PDF inválido"
   );
  }

  jdbc.execute(
          "CREATE TABLE IF NOT EXISTS comprobante_enlace "
                  + "(token varchar(64) PRIMARY KEY, "
                  + "venta_id bigint NOT NULL, "
                  + "pdf bytea NOT NULL, "
                  + "vence timestamptz NOT NULL)"
  );

  jdbc.update(
          "DELETE FROM comprobante_enlace WHERE vence < now()"
  );

  byte[] random = new byte[32];

  new SecureRandom().nextBytes(random);

  String token = HexFormat.of().formatHex(random);

  jdbc.update(
          "INSERT INTO comprobante_enlace"
                  + "(token,venta_id,pdf,vence) "
                  + "VALUES (?,?,?,now()+interval '30 days')",
          token,
          id,
          pdf
  );

  return Map.of(
          "url",
          publicBase.replaceAll("/+$", "")
                  + "/ventas/comprobante-publico/"
                  + token
  );
 }

 @GetMapping("/comprobante-publico/{token}")
 public ResponseEntity<byte[]> descargar(
         @PathVariable String token
 ) {

  if (!token.matches("[a-f0-9]{64}")) {
   throw new ResponseStatusException(
           HttpStatus.NOT_FOUND
   );
  }

  jdbc.execute(
          "CREATE TABLE IF NOT EXISTS comprobante_enlace "
                  + "(token varchar(64) PRIMARY KEY, "
                  + "venta_id bigint NOT NULL, "
                  + "pdf bytea NOT NULL, "
                  + "vence timestamptz NOT NULL)"
  );

  var filas = jdbc.query(
          "SELECT venta_id,pdf "
                  + "FROM comprobante_enlace "
                  + "WHERE token=? AND vence>now()",

          (rs, n) -> ResponseEntity.ok()
                  .contentType(MediaType.APPLICATION_PDF)
                  .header(
                          "Content-Disposition",
                          "inline; filename=comprobante-"
                                  + rs.getLong(1) + ".pdf"
                  )
                  .header(
                          "Cache-Control",
                          "no-store"
                  )
                  .header(
                          "X-Content-Type-Options",
                          "nosniff"
                  )
                  .header(
                          "Referrer-Policy",
                          "no-referrer"
                  )
                  .body(rs.getBytes(2)),

          token
  );

  if (filas.isEmpty()) {
   throw new ResponseStatusException(
           HttpStatus.NOT_FOUND,
           "Enlace inválido o vencido"
   );
  }

  return filas.get(0);
 }

 @PostMapping(
         value = "/{id}/correo",
         consumes = "multipart/form-data"
 )
 @ResponseStatus(HttpStatus.NO_CONTENT)
 public void enviar(
         @PathVariable Long id,
         @RequestParam String correo,
         @RequestParam MultipartFile archivo
 ) {

  ventas.obtenerVenta(id);

  if (!gmail.configurado()) {

   throw new ResponseStatusException(
           HttpStatus.SERVICE_UNAVAILABLE,
           "Gmail API no configurada"
   );
  }

  try {

   var direccion =
           new InternetAddress(correo, true);

   direccion.validate();

   if (!direccion.getAddress().equals(correo)
           || !correo.contains("@")) {

    throw new IllegalArgumentException();
   }

  } catch (Exception e) {

   throw new ResponseStatusException(
           HttpStatus.BAD_REQUEST,
           "Correo inválido"
   );
  }

  try {

   byte[] pdf = archivo.getBytes();

   if (!pdfValido(pdf)) {

    throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST,
            "PDF inválido o demasiado grande"
    );
   }

   gmail.enviarComprobante(
           id,
           correo,
           pdf
   );

  } catch (ResponseStatusException e) {

   throw e;

  } catch (Exception e) {

   log.error(
           "Error enviando comprobante de venta {}: {}",
           id,
           e.getClass().getSimpleName()
   );

   throw new ResponseStatusException(
           HttpStatus.BAD_GATEWAY,
           "No se pudo enviar el correo mediante Gmail API"
   );
  }
 }
}
