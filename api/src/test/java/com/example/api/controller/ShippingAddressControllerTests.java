package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.dto.ShippingAddressRequests;
import com.example.api.entity.ShippingAddressEntity;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ShippingAddressService;

@WebMvcTest(ShippingAddressController.class)
@Import(SecurityConfiguration.class)
class ShippingAddressControllerTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private ShippingAddressService addresses;
    @MockitoBean private JwtDecoder jwtDecoder;

    @Test
    void listsOnlyTheJwtAccountsAddresses() throws Exception {
        authenticate();
        ShippingAddressEntity address = new ShippingAddressEntity();
        address.setId(11L);
        address.setUserId(7);
        address.setReceiverPhone("13800138000");
        address.setReceiverAddress("北京市海淀区1号");
        address.setIsDefault(true);
        when(this.addresses.fetch(7)).thenReturn(List.of(address));
        this.mvc.perform(get("/user/addresses?userId=999").header(HttpHeaders.AUTHORIZATION, "Bearer address-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.addresses[0].id").value(11))
            .andExpect(jsonPath("$.payload.addresses[0].isDefault").value(true))
            .andExpect(jsonPath("$.payload.addresses[0].userId").doesNotExist());
        verify(this.addresses).fetch(7);
    }

    @Test
    void writesUsingJwtIdentityAndValidatesBeforeCallingTheService() throws Exception {
        authenticate();
        when(this.addresses.create(eq(7), any())).thenReturn(new ShippingAddressEntity());
        this.mvc.perform(post("/user/addresses/create").header(HttpHeaders.AUTHORIZATION, "Bearer address-token")
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"userId":999,"id":123,"label":"公司","receiverPhone":"13800138000",
                 "receiverAddress":"北京市海淀区1号","isDefault":true}
                """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(this.addresses).create(7, new ShippingAddressRequests.Save("公司", "13800138000", "北京市海淀区1号", true));
        this.mvc.perform(post("/user/addresses/11/update").header(HttpHeaders.AUTHORIZATION, "Bearer address-token")
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"receiverPhone":"12345","receiverAddress":" "}
                """))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
    }

    @Test
    void defaultAndDeleteOperationsAlsoUseJwtIdentity() throws Exception {
        authenticate();
        this.mvc.perform(post("/user/addresses/11/default?userId=999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer address-token")).andExpect(status().isOk());
        this.mvc.perform(post("/user/addresses/11/delete?userId=999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer address-token")).andExpect(status().isOk());
        verify(this.addresses).setDefault(7, 11L);
        verify(this.addresses).delete(7, 11L);
    }

    @Test
    void anonymousUsersCannotReadOrWriteAddresses() throws Exception {
        this.mvc.perform(get("/user/addresses")).andExpect(status().isUnauthorized());
        this.mvc.perform(post("/user/addresses/create").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized());
        this.mvc.perform(post("/user/addresses/11/delete")).andExpect(status().isUnauthorized());
        verifyNoInteractions(this.addresses);
    }

    private void authenticate() {
        when(this.jwtDecoder.decode("address-token")).thenReturn(Jwt.withTokenValue("address-token")
            .header("alg", "RS256").subject("address-user").claim("userId", 7L).claim("role", "user").build());
    }
}
