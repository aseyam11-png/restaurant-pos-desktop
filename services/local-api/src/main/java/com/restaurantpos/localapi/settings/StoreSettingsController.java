package com.restaurantpos.localapi.settings;

import com.restaurantpos.localapi.settings.StoreSettingsDtos.StoreSettingsView;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.UpdateStoreSettingsRequest;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/settings/store")
public class StoreSettingsController {
    private final StoreSettingsService service;

    public StoreSettingsController(StoreSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public StoreSettingsView get() {
        return service.get();
    }

    @PutMapping
    public StoreSettingsView update(@Valid @RequestBody UpdateStoreSettingsRequest request) {
        return service.update(request);
    }
}
