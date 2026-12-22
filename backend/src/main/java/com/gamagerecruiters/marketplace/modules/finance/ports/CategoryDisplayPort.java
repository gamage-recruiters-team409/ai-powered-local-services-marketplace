package com.gamagerecruiters.marketplace.modules.finance.ports;

import java.util.Map;

public interface CategoryDisplayPort {
    Map<String, String> getCategoryNames();
    String getCategoryName(String categoryId);
}
