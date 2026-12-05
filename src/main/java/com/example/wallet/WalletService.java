package com.example.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

@Service
public class WalletService {
    private final WalletRepository repository;
    private final ObjectMapper mapper;
    private final Path dataFile;
    private final Map<String, TransferResult> idempotency = new HashMap<>();

    public WalletService(WalletRepository repository, ObjectMapper mapper,
                         @Value("${wallet.data-file:}") String dataFile) {
        this.repository = repository;
        this.mapper = mapper;
        this.dataFile = dataFile == null || dataFile.isBlank() ? null : Path.of(dataFile);
        load();
    }

    public synchronized Account createAccount() {
        Account result = repository.create();
        persist();
        return result;
    }

    public synchronized Account balance(String accountId) { return requireAccount(accountId); }

    public synchronized Account deposit(String accountId, long amountPaise) {
        requirePositive(amountPaise);
        Account account = requireAccount(accountId);
        long updated;
        try { updated = Math.addExact(account.balancePaise(), amountPaise); }
        catch (ArithmeticException ex) { throw new WalletException(HttpStatus.BAD_REQUEST, "Balance overflow"); }
        Account result = repository.save(new Account(accountId, updated));
        persist();
        return result;
    }

    public synchronized TransferResult transfer(String fromId, String toId, long amountPaise, String idempotencyKey) {
        requirePositive(amountPaise);
        if (fromId.equals(toId)) throw new WalletException(HttpStatus.BAD_REQUEST, "Source and destination must differ");
        if (idempotencyKey != null && !idempotencyKey.isBlank() && idempotency.containsKey(idempotencyKey))
            return idempotency.get(idempotencyKey);

        Account from = requireAccount(fromId);
        Account to = requireAccount(toId);
        if (from.balancePaise() < amountPaise)
            throw new WalletException(HttpStatus.CONFLICT, "Insufficient funds");
        long newDestination;
        try { newDestination = Math.addExact(to.balancePaise(), amountPaise); }
        catch (ArithmeticException ex) { throw new WalletException(HttpStatus.BAD_REQUEST, "Balance overflow"); }

        Account debited = new Account(fromId, from.balancePaise() - amountPaise);
        Account credited = new Account(toId, newDestination);
        TransferResult result = new TransferResult(fromId, toId, amountPaise, debited, credited);
        boolean hasIdempotencyKey = idempotencyKey != null && !idempotencyKey.isBlank();

        try {
            repository.save(debited);
            repository.save(credited);
            if (hasIdempotencyKey) idempotency.put(idempotencyKey, result);
            persist();
            return result;
        } catch (RuntimeException failure) {
            // The service lock prevents readers from seeing this intermediate state.
            // Restore both rows if either write or the configured snapshot fails.
            try {
                repository.save(from);
                repository.save(to);
                if (hasIdempotencyKey) idempotency.remove(idempotencyKey);
                persist();
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    private Account requireAccount(String id) {
        return repository.find(id).orElseThrow(() -> new WalletException(HttpStatus.NOT_FOUND, "Account not found: " + id));
    }
    private static void requirePositive(long amount) {
        if (amount <= 0) throw new WalletException(HttpStatus.BAD_REQUEST, "Amount must be positive paise");
    }

    private void load() {
        if (dataFile == null || !Files.exists(dataFile)) return;
        try {
            PersistedState state = mapper.readValue(dataFile.toFile(), PersistedState.class);
            repository.restore(state.accounts() == null ? Map.of() : state.accounts());
            if (state.idempotency() != null) idempotency.putAll(state.idempotency());
        } catch (IOException e) { throw new IllegalStateException("Unable to load wallet data from " + dataFile, e); }
    }

    private void persist() {
        if (dataFile == null) return;
        try {
            Path parent = dataFile.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            mapper.writeValue(temp.toFile(), new PersistedState(repository.snapshot(), idempotency));
            try { Files.move(temp, dataFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
            catch (java.nio.file.AtomicMoveNotSupportedException ignored) { Files.move(temp, dataFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { throw new IllegalStateException("Unable to persist wallet data to " + dataFile, e); }
    }

    public record TransferResult(String fromAccountId, String toAccountId, long amountPaise,
                                 Account fromAccount, Account toAccount) { }
    public record PersistedState(Map<String, Account> accounts, Map<String, TransferResult> idempotency) { }
}
