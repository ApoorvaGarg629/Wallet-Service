package com.example.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {
    @Mock WalletRepository repository;

    @Test void successfulTransferMovesMoney() {
        when(repository.find("a")).thenReturn(java.util.Optional.of(new Account("a", 1000L)));
        when(repository.find("b")).thenReturn(java.util.Optional.of(new Account("b", 200L)));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        WalletService service = new WalletService(repository, new ObjectMapper(), "");
        WalletService.TransferResult transfer = service.transfer("a", "b", 300L, null);
        assertEquals(700L, transfer.fromAccount().balancePaise());
        assertEquals(500L, transfer.toAccount().balancePaise());
    }

    @Test void refusesTransferThatWouldOverdraw() {
        when(repository.find("a")).thenReturn(java.util.Optional.of(new Account("a", 10L)));
        when(repository.find("b")).thenReturn(java.util.Optional.of(new Account("b", 0L)));
        WalletException error = assertThrows(WalletException.class,
                () -> new WalletService(repository, new ObjectMapper(), "").transfer("a", "b", 11L, null));
        assertEquals(HttpStatus.CONFLICT, error.status());
        verify(repository, never()).save(any());
    }

    @Test void rollsBackDebitWhenCreditWriteFails() {
        when(repository.find("a")).thenReturn(java.util.Optional.of(new Account("a", 1000L)));
        when(repository.find("b")).thenReturn(java.util.Optional.of(new Account("b", 200L)));
        AtomicInteger writes = new AtomicInteger();
        doAnswer(invocation -> {
            if (writes.incrementAndGet() == 2) throw new IllegalStateException("simulated credit write failure");
            return invocation.getArgument(0);
        }).when(repository).save(any());

        WalletService service = new WalletService(repository, new ObjectMapper(), "");
        assertThrows(IllegalStateException.class, () -> service.transfer("a", "b", 300L, null));

        var savedAccounts = org.mockito.ArgumentCaptor.forClass(Account.class);
        verify(repository, times(4)).save(savedAccounts.capture());
        assertEquals(java.util.List.of(
                new Account("a", 700L), new Account("b", 500L),
                new Account("a", 1000L), new Account("b", 200L)), savedAccounts.getAllValues());
    }

    @Test void simultaneousTransfersPreserveTotalBalance() throws Exception {
        InMemoryWalletRepository repository = new InMemoryWalletRepository();
        ObjectMapper mapper = new ObjectMapper();
        WalletService service = new WalletService(repository, mapper, "");
        Account source = service.createAccount(), one = service.createAccount(), two = service.createAccount();
        service.deposit(source.id(), 1000L);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        var first = pool.submit(() -> transferSucceedsAfter(start, service, source.id(), one.id()));
        var second = pool.submit(() -> transferSucceedsAfter(start, service, source.id(), two.id()));
        start.countDown();
        boolean firstSucceeded = first.get(5, TimeUnit.SECONDS);
        boolean secondSucceeded = second.get(5, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertNotEquals(firstSucceeded, secondSucceeded, "exactly one transfer should succeed");
        long total = service.balance(source.id()).balancePaise() + service.balance(one.id()).balancePaise() + service.balance(two.id()).balancePaise();
        assertEquals(1000L, total);
        assertTrue(service.balance(source.id()).balancePaise() >= 0);
    }

    @Test void idempotencyKeyAppliesTransferOnce() {
        WalletService service = new WalletService(new InMemoryWalletRepository(), new ObjectMapper(), "");
        Account a = service.createAccount(), b = service.createAccount();
        service.deposit(a.id(), 100L);
        service.transfer(a.id(), b.id(), 40L, "request-1");
        service.transfer(a.id(), b.id(), 40L, "request-1");
        assertEquals(60L, service.balance(a.id()).balancePaise());
        assertEquals(40L, service.balance(b.id()).balancePaise());
    }

    @Test void snapshotRestoresStateAfterServiceRestart(@TempDir Path dir) {
        Path file = dir.resolve("wallet.json");
        WalletService before = new WalletService(new InMemoryWalletRepository(), new ObjectMapper(), file.toString());
        Account account = before.createAccount();
        before.deposit(account.id(), 975L);
        WalletService after = new WalletService(new InMemoryWalletRepository(), new ObjectMapper(), file.toString());
        assertEquals(975L, after.balance(account.id()).balancePaise());
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
    }

    private static boolean transferSucceedsAfter(CountDownLatch start, WalletService service,
                                                  String sourceId, String destinationId) {
        await(start);
        try {
            service.transfer(sourceId, destinationId, 800L, null);
            return true;
        } catch (WalletException refused) {
            if (refused.status() != HttpStatus.CONFLICT) throw refused;
            return false;
        }
    }
}
