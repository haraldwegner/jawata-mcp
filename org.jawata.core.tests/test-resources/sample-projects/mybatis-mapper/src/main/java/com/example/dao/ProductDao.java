package com.example.dao;

import java.util.List;

public interface ProductDao {

    List<String> getUpdateInfo(long id);

    int countAll();

    List<String> search(String term);

    List<String> search(String term, int limit);
}
