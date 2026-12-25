package com.rentaldesk.tenant.api;

import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.MoneyFormat;
import com.rentaldesk.tenant.domain.LateFeeRule;
import com.rentaldesk.tenant.domain.LateFeeType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@Schema(name = "LateFeeRule")
public record LateFeeRuleDto(
    @NotNull LateFeeType type,
    @NotNull @MoneyFormat String value,
    @NotNull @Min(0) @Max(1440) Integer graceMinutes) {

  public static LateFeeRuleDto of(LateFeeRule rule) {
    return new LateFeeRuleDto(
        rule.type(), Money.round(rule.value()).toPlainString(), rule.graceMinutes());
  }

  LateFeeRule toRule() {
    return new LateFeeRule(type, Money.parse(value), graceMinutes);
  }
}
