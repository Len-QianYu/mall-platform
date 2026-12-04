package com.example.api.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.api.dto.ShippingAddressRequests;
import com.example.api.exception.ValidateFailedException;
import com.example.api.service.ShippingAddressService;
import com.example.api.utils.CurrentUser;
import com.example.api.utils.ResultTemplate;

@RestController
@RequestMapping("/user/addresses")
public class ShippingAddressController {
    private final ShippingAddressService addresses;

    public ShippingAddressController(ShippingAddressService addresses) { this.addresses = addresses; }

    @GetMapping
    public ResultTemplate index(@AuthenticationPrincipal Jwt jwt) {
        return new ResultTemplate().putPayload("addresses", this.addresses.fetch(CurrentUser.id(jwt)));
    }

    @PostMapping("/create")
    public ResultTemplate create(@RequestBody @Validated ShippingAddressRequests.Save fields,
        BindingResult bindingResult, @AuthenticationPrincipal Jwt jwt) {
        validate(bindingResult);
        return new ResultTemplate().putPayload("address", this.addresses.create(CurrentUser.id(jwt), fields));
    }

    @PostMapping("/{id}/update")
    public ResultTemplate update(@PathVariable Long id, @RequestBody @Validated ShippingAddressRequests.Save fields,
        BindingResult bindingResult, @AuthenticationPrincipal Jwt jwt) {
        validate(bindingResult);
        return new ResultTemplate().putPayload("address", this.addresses.update(CurrentUser.id(jwt), id, fields));
    }

    @PostMapping("/{id}/default")
    public ResultTemplate setDefault(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        this.addresses.setDefault(CurrentUser.id(jwt), id);
        return new ResultTemplate().putPayload("message", "默认地址已更新");
    }

    @PostMapping("/{id}/delete")
    public ResultTemplate delete(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        this.addresses.delete(CurrentUser.id(jwt), id);
        return new ResultTemplate().putPayload("message", "收货地址已删除");
    }

    private static void validate(BindingResult result) {
        if (result.hasErrors()) throw new ValidateFailedException("请填写有效的手机号和收货地址，地址标签最多32个字符");
    }
}
