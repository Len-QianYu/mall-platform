package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.entity.ProductEntity;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ProductService;

@WebMvcTest(ProductController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class })
class ProductQueryTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private ProductService products;
    @MockitoBean private JwtDecoder jwtDecoder;

    @Test
    void guestBudgetQueriesApplyTheSameRangeToCountAndList() throws Exception {
        BigDecimal minimum = new BigDecimal("50");
        BigDecimal maximum = new BigDecimal("200");
        ProductEntity product = new ProductEntity();
        product.setId(7);
        product.setName("GPT 玩偶");
        product.setPrice(new BigDecimal("129.00"));
        product.setStock(5);
        when(this.products.countOnSale("GPT", null, minimum, maximum)).thenReturn(1);
        when(this.products.fetchOnSale(any(), any(), any(), any(), any(), any())).thenReturn(List.of(product));
        this.mvc.perform(get("/product").param("keyword", "GPT").param("minPrice", "50")
            .param("maxPrice", "200").param("sort", "price_asc"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.payload.products[0].price").value(129))
            .andExpect(jsonPath("$.payload.pagination.total").value(1));
        verify(this.products).countOnSale("GPT", null, minimum, maximum);
        verify(this.products).fetchOnSale(eq("GPT"), eq(null), eq("price_asc"), any(), eq(minimum), eq(maximum));
    }

    @ParameterizedTest
    @CsvSource({ "-1,100", "100,1", "0,100000000", "0.001,100" })
    void invalidPriceRangesDoNotQueryTheDatabase(String minimum, String maximum) throws Exception {
        this.mvc.perform(get("/product").param("minPrice", minimum).param("maxPrice", maximum))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(false));
        verifyNoInteractions(this.products);
    }
}
