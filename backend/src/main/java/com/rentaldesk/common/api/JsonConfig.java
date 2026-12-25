package com.rentaldesk.common.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.rentaldesk.common.domain.Money;
import java.math.BigDecimal;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
class JsonConfig {

  @Bean
  JacksonModule moneyModule() {
    return new SimpleModule("money").addSerializer(BigDecimal.class, new AmountSerializer(false));
  }

  /** A number is not accepted where the contract asks for a string, such as an amount. */
  @Bean
  JsonMapperBuilderCustomizer strictStrings() {
    return builder ->
        builder.withCoercionConfig(
            LogicalType.Textual,
            config ->
                config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
  }

  /**
   * Writes amounts as strings with two decimals. A property annotated with the shape NUMBER, for
   * example a percentage, stays a number.
   */
  private static final class AmountSerializer extends StdSerializer<BigDecimal> {

    private final boolean asNumber;

    AmountSerializer(boolean asNumber) {
      super(BigDecimal.class);
      this.asNumber = asNumber;
    }

    @Override
    public ValueSerializer<?> createContextual(
        SerializationContext context, BeanProperty property) {
      JsonFormat.Value format = findFormatOverrides(context, property, BigDecimal.class);
      return new AmountSerializer(format != null && format.getShape() == JsonFormat.Shape.NUMBER);
    }

    @Override
    public void serialize(BigDecimal value, JsonGenerator output, SerializationContext context) {
      if (asNumber) {
        output.writeNumber(value);
      } else {
        output.writeString(Money.round(value).toPlainString());
      }
    }
  }
}
