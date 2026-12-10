import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

public final class LibraryEndToEndTest {
    public static void main(String[] args) {
        fifoCheckout();
        copyIdentityAndEligibility();
        overdueAndLoanHistory();
        holdDeadline();
        borrowingDifferentCopyReleasesReadyHold();
        sameTitleCannotBeBorrowedTwice();
        holdExpiresAndReassigns();
        System.out.println("PASS: 7 end-to-end scenarios");
    }

    private static void fifoCheckout() {
        var clock = new TestClock();
        var notifications = new ArrayList<String>();
        var lib = fixture(clock, notifications);
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        reject("none may be available", () -> lib.reservations.reserveItem("B", "book"));
        var loan = lib.circulation.borrowItem("A", "one");
        equal(clock.today().plusWeeks(1), loan.dueDate, "book due date");
        reject("already has this title", () -> lib.reservations.reserveItem("A", "book"));
        var b = lib.reservations.reserveItem("B", "book");
        var c = lib.reservations.reserveItem("C", "book");
        equal(HoldStatus.WAITING, b.status, "reserve while checked out");
        reject("already has a reservation", () -> lib.reservations.reserveItem("B", "book"));
        reject("does not hold the active loan", () -> lib.circulation.returnItem("B", "one"));

        clock.advance(1);
        equal(LoanStatus.RETURNED, lib.circulation.returnItem("A", "one").status(), "on-time return");
        equal(HoldStatus.READY, b.status, "first requester receives hold");
        equal(HoldStatus.WAITING, c.status, "second requester still waits");
        equal(CopyStatus.ON_HOLD, lib.copy("one").status, "copy held");
        equal(clock.today().plusDays(3), b.deadline, "pickup deadline");
        equal(List.of("B:one"), notifications, "first notification");
        reject("not available to this member", () -> lib.circulation.borrowItem("C", "one"));
        equal(HoldStatus.READY, b.status, "wrong member does not consume hold");

        lib.circulation.borrowItem("B", "one");
        equal(HoldStatus.FULFILLED, b.status, "right member fulfills hold");
        equal(CopyStatus.ON_LOAN, lib.copy("one").status, "held copy is now checked out");
        lib.circulation.returnItem("B", "one");
        equal(HoldStatus.READY, c.status, "next requester receives hold");
        equal(List.of("B:one", "C:one"), notifications, "one notification per handoff");
        lib.circulation.borrowItem("C", "one");
        lib.circulation.returnItem("C", "one");
        equal(CopyStatus.AVAILABLE, lib.copy("one").status, "available with no waiters");
    }

    private static void copyIdentityAndEligibility() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("audio", ItemType.AUDIOBOOK);
        lib.addTitle("dvd", ItemType.DVD);
        for (int i = 1; i <= 6; i++) lib.addCopy(i < 4 ? "audio" : "dvd", "copy-" + i);
        var audio = lib.circulation.borrowItem("A", "copy-1");
        equal(CopyStatus.AVAILABLE, lib.copy("copy-2").status, "sibling copy stays available");
        equal(clock.today().plusWeeks(2), audio.dueDate, "audiobook due date");
        for (int i = 2; i <= 5; i++) lib.circulation.borrowItem("A", "copy-" + i);
        equal(clock.today().plusWeeks(3), lib.copy("copy-5").activeLoan.dueDate, "DVD due date");
        reject("five active loans", () -> lib.circulation.borrowItem("A", "copy-6"));
        reject("Unknown copy", () -> lib.circulation.borrowItem("A", "dvd"));
        lib.circulation.returnItem("A", "copy-1");
        equal(CopyStatus.AVAILABLE, lib.copy("copy-1").status, "return releases exact copy");
        lib.circulation.borrowItem("A", "copy-6");
    }

    private static void overdueAndLoanHistory() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        lib.addCopy("book", "two");
        lib.circulation.borrowItem("A", "one");
        clock.advance(8);
        reject("overdue loan", () -> lib.circulation.borrowItem("A", "two"));
        var loan = lib.circulation.returnItem("A", "one");
        equal(LoanStatus.RETURNED_LATE, loan.status(), "late return status");
        equal(clock.today(), loan.returnedOn, "recorded return date");
        lib.circulation.borrowItem("A", "two");
    }

    private static void holdDeadline() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        lib.circulation.borrowItem("A", "one");
        var b = lib.reservations.reserveItem("B", "book");
        lib.circulation.returnItem("A", "one");
        clock.advance(3);
        lib.circulation.borrowItem("B", "one");
        equal(HoldStatus.FULFILLED, b.status, "hold consumed on deadline day");
    }

    private static void borrowingDifferentCopyReleasesReadyHold() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        lib.addCopy("book", "two");
        lib.circulation.borrowItem("A", "one");
        lib.circulation.borrowItem("C", "two");
        var b = lib.reservations.reserveItem("B", "book");
        lib.circulation.returnItem("A", "one");
        lib.circulation.returnItem("C", "two");
        equal(HoldStatus.READY, b.status, "one copy is held");
        equal(CopyStatus.AVAILABLE, lib.copy("two").status, "returned copy has no waiting hold");

        lib.circulation.borrowItem("B", "two");
        equal(HoldStatus.FULFILLED, b.status, "reservation closes after borrowing another copy");
        equal(CopyStatus.AVAILABLE, lib.copy("one").status, "held copy is released");
    }

    private static void sameTitleCannotBeBorrowedTwice() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        lib.addCopy("book", "two");
        lib.circulation.borrowItem("A", "one");
        reject("already has this title", () -> lib.circulation.borrowItem("A", "two"));
    }

    private static void holdExpiresAndReassigns() {
        var clock = new TestClock();
        var lib = fixture(clock, new ArrayList<>());
        lib.addTitle("book", ItemType.BOOK);
        lib.addCopy("book", "one");
        lib.circulation.borrowItem("A", "one");
        var b = lib.reservations.reserveItem("B", "book");
        var c = lib.reservations.reserveItem("C", "book");
        lib.circulation.returnItem("A", "one");
        equal(HoldStatus.READY, b.status, "first hold is assigned");
        equal(HoldStatus.WAITING, c.status, "second hold remains waiting");
        clock.advance(4);
        lib.circulation.borrowItem("C", "one");
        equal(HoldStatus.EXPIRED, b.status, "expired hold is closed");
        equal(HoldStatus.FULFILLED, c.status, "copy is reassigned and consumed");
    }

    private static Library fixture(TestClock clock, List<String> notifications) {
        var lib = new Library(clock, (member, hold) -> notifications.add(member.id + ":" + hold.heldCopy.id));
        for (var id : List.of("A", "B", "C")) lib.addMember(id);
        return lib;
    }

    private static void reject(String expected, Runnable operation) {
        try {
            operation.run();
        } catch (LibraryRuleException e) {
            if (e.getMessage().contains(expected)) return;
            throw new AssertionError("Expected '" + expected + "' but received '" + e.getMessage() + "'", e);
        }
        throw new AssertionError("Expected rejection: " + expected);
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!expected.equals(actual)) {
            throw new AssertionError(context + ": expected " + expected + ", got " + actual);
        }
    }

    private static final class TestClock extends Clock {
        private LocalDate date = LocalDate.of(2026, 1, 10);
        LocalDate today() { return date; }
        void advance(int days) { date = date.plusDays(days); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return date.atStartOfDay().toInstant(ZoneOffset.UTC); }
    }
}
