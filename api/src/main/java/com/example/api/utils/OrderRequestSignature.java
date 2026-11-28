package com.example.api.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.example.api.dto.TradeRequests;

import tools.jackson.databind.json.JsonMapper;

/** The same canonical content is used by queued requests and persisted idempotency. */
public final class OrderRequestSignature {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private OrderRequestSignature() {}

    public static Map<Integer, Integer> quantities(TradeRequests.OrderCreate request) {
        Map<Integer, Integer> quantities = new TreeMap<>();
        for (TradeRequests.OrderCreateItem item : request.items()) {
            quantities.merge(item.productId(), item.quantity(), Integer::sum);
        }
        return quantities;
    }

    public static String hash(TradeRequests.OrderCreate request, Map<Integer, Integer> quantities) {
        OrderContent content = new OrderContent(quantities.entrySet().stream().map(entry ->
            new TradeRequests.OrderCreateItem(entry.getKey(), entry.getValue())).toList(),
            Boolean.TRUE.equals(request.fromCart()), request.receiverName(), request.receiverPhone(),
            request.receiverAddress(), request.remark() == null ? "" : request.remark());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // Preserve the existing format so orders created before this upgrade can be retried.
            if (request.seckillActivityId() != null) {
                digest.update(("seckill:" + request.seckillActivityId() + ":").getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest(MAPPER.writeValueAsBytes(content)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private record OrderContent(List<TradeRequests.OrderCreateItem> items, boolean fromCart,
        String receiverName, String receiverPhone, String receiverAddress, String remark) {}
}
