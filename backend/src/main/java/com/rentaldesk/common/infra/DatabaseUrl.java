package com.rentaldesk.common.infra;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/** Splits a connection address of the form postgresql://user:password@host:port/db?options. */
public record DatabaseUrl(String jdbcUrl, String user, String password) {

  private static final int DEFAULT_PORT = 5432;

  public static DatabaseUrl parse(String address) {
    if (address.startsWith("jdbc:")) {
      return new DatabaseUrl(address, null, null);
    }
    URI uri = URI.create(address);
    if (uri.getHost() == null || !uri.getScheme().startsWith("postgres")) {
      throw new IllegalArgumentException("DATABASE_URL must start with postgresql:// or jdbc:");
    }
    int port = uri.getPort() < 0 ? DEFAULT_PORT : uri.getPort();
    String options =
        uri.getRawQuery() == null
            ? ""
            : "?" + uri.getRawQuery().replace("channel_binding=", "channelBinding=");
    String[] login =
        uri.getRawUserInfo() == null ? new String[0] : uri.getRawUserInfo().split(":", 2);
    return new DatabaseUrl(
        "jdbc:postgresql://" + uri.getHost() + ":" + port + uri.getRawPath() + options,
        login.length > 0 ? decode(login[0]) : null,
        login.length > 1 ? decode(login[1]) : null);
  }

  private static String decode(String text) {
    return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
  }
}
