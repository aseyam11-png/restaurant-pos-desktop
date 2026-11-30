package com.restaurantpos.localapi.auth;

import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.auth.AuthDtos.*;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final AuthService service;

    public UserController(AuthService service) {
        this.service = service;
    }

    @GetMapping
    public List<StaffView> list() {
        return service.listStaff();
    }

    @PostMapping
    public ResponseEntity<StaffView> create(@Valid @RequestBody CreateStaffRequest request) {
        return ResponseEntity.ok(service.createStaff(request));
    }

    @PatchMapping("/{id}/deactivate")
    public ResponseEntity<Void> deactivate(@PathVariable UUID id) {
        service.deactivateStaff(id);
        return ResponseEntity.noContent().build();
    }
}
