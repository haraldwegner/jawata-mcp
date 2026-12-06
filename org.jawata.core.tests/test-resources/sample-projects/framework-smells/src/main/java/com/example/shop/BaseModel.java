package com.example.shop;

import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
public class BaseModel {
    private Integer id;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public boolean isNew() {
        return id == null;
    }

    public String describe() {
        return "model " + id;
    }

    public int weight() {
        return 1;
    }
}
