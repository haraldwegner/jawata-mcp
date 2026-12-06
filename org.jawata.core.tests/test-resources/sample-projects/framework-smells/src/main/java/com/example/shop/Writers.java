package com.example.shop;

public class Writers {

    public void rename(Customer customer, PlainChild child) {
        customer.setName("x");
        child.setName("y");
        customer.setId(1);
        child.setId(2);
    }
}
