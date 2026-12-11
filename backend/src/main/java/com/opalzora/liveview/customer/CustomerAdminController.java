package com.opalzora.liveview.customer;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.customer.CustomerDtos.Customer;
import com.opalzora.liveview.customer.CustomerDtos.CustomerWithPassword;
import com.opalzora.liveview.customer.CustomerDtos.Page;
import com.opalzora.liveview.customer.CustomerDtos.StatusResult;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Customer management. /api/admin/** requires ROLE_ADMIN (read from the database); every write needs CSRF. */
@RestController
@Validated
@RequestMapping("/api/admin/customers")
public class CustomerAdminController {

    private final CustomerService service;

    public CustomerAdminController(CustomerService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Page> list(@RequestParam(required = false) @Size(max = 100) String q,
                                  @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
                                  @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(service.list(q, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<Customer> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Customer> create(@AuthenticationPrincipal LiveViewPrincipal admin,
                                        @Valid @RequestBody CustomerDtos.CreateRequest body,
                                        HttpServletRequest req, HttpServletResponse res) {
        noStore(res);
        return ApiResponse.ok(service.create(body, admin, req.getRemoteAddr()));
    }

    @PutMapping("/{id}")
    public ApiResponse<Customer> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                        @Valid @RequestBody CustomerDtos.UpdateRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(id, body, admin, req.getRemoteAddr()));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<StatusResult> status(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                            @Valid @RequestBody CustomerDtos.StatusRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.setActive(id, body.active(), admin, req.getRemoteAddr()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id, HttpServletRequest req) {
        service.delete(id, admin, req.getRemoteAddr());
    }

    @PostMapping("/{id}/reset-password")
    public ApiResponse<CustomerWithPassword> resetPassword(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                                           HttpServletRequest req, HttpServletResponse res) {
        noStore(res);
        return ApiResponse.ok(service.resetPassword(id, admin, req.getRemoteAddr()));
    }

    private static void noStore(HttpServletResponse res) {
        res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
