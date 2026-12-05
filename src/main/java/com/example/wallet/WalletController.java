package com.example.wallet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/accounts")
public class WalletController {
    private final WalletService service;
    public WalletController(WalletService service) { this.service = service; }

    @PostMapping public Account create() { return service.createAccount(); }
    @GetMapping("/{id}") public Account balance(@PathVariable String id) { return service.balance(id); }
    @PostMapping("/{id}/deposits") @ResponseStatus(HttpStatus.OK)
    public Account deposit(@PathVariable String id, @Valid @RequestBody AmountRequest request) {
        return service.deposit(id, request.amountPaise());
    }
    @PostMapping("/transfers") @ResponseStatus(HttpStatus.OK)
    public WalletService.TransferResult transfer(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                  @Valid @RequestBody TransferRequest request) {
        return service.transfer(request.fromAccountId(), request.toAccountId(), request.amountPaise(), key);
    }

    public record AmountRequest(@Positive long amountPaise) { }
    public record TransferRequest(@NotBlank String fromAccountId, @NotBlank String toAccountId,
                                  @Positive long amountPaise) { }
}
