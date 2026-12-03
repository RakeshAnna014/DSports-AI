package com.dsports.payment.domain.payment.model;

/** What a payment is for. {@code payments.order_id} holds the id of an order or of a ground booking; this says which. */
public enum PayableType {
    ORDER,
    BOOKING
}
