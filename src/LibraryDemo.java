import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class LibraryDemo {
    private LibraryDemo() {}

    public static void main(String[] args) {
        var library = new Library(Clock.systemDefaultZone(), (member, reservation) ->
            System.out.printf("Notify %s: %s is ready until %s%n",
                member.id, reservation.heldCopy.id, reservation.deadline));
        library.addMember("A");
        library.addMember("B");
        library.addTitle("title-1", ItemType.BOOK);
        library.addCopy("title-1", "copy-1");

        var loan = library.circulation.borrowItem("A", "copy-1");
        System.out.println("A borrowed copy-1, due " + loan.dueDate);
        var hold = library.reservations.reserveItem("B", "title-1");
        System.out.println("B reservation: " + hold.status);
        library.circulation.returnItem("A", "copy-1");
        System.out.println("B reservation after return: " + hold.status);
        library.circulation.borrowItem("B", "copy-1");
        System.out.println("B checked out copy-1; B reservation: " + hold.status);
    }
}

enum ItemType { BOOK, AUDIOBOOK, DVD }
enum CopyStatus { AVAILABLE, ON_LOAN, ON_HOLD }
enum HoldStatus { WAITING, READY, FULFILLED, EXPIRED }
enum LoanStatus { ACTIVE, RETURNED, RETURNED_LATE }

final class LibraryRuleException extends RuntimeException {
    LibraryRuleException(String message) { super(message); }
}

final class LoanPolicy {
    LocalDate dueDateFor(ItemCopy copy, LocalDate today) {
        return today.plusWeeks(switch (copy.title.type) {
            case BOOK -> 1;
            case AUDIOBOOK -> 2;
            case DVD -> 3;
        });
    }
}

final class Loan {
    final Member borrower;
    final ItemCopy copy;
    final LocalDate borrowedOn;
    final LocalDate dueDate;
    LocalDate returnedOn;

    Loan(Member borrower, ItemCopy copy, LocalDate borrowedOn, LocalDate dueDate) {
        this.borrower = borrower;
        this.copy = copy;
        this.borrowedOn = borrowedOn;
        this.dueDate = dueDate;
    }

    LoanStatus status() {
        if (returnedOn == null) return LoanStatus.ACTIVE;
        return returnedOn.isAfter(dueDate) ? LoanStatus.RETURNED_LATE : LoanStatus.RETURNED;
    }

    boolean isOverdue(LocalDate today) {
        return returnedOn == null && today.isAfter(dueDate);
    }

    void close(LocalDate today) {
        if (returnedOn != null || today.isBefore(borrowedOn)) {
            throw new LibraryRuleException("Loan cannot close on this date");
        }
        returnedOn = today;
    }
}

final class Reservation {
    final Member member;
    final CatalogItem title;
    final LocalDate requestedOn;
    HoldStatus status = HoldStatus.WAITING;
    ItemCopy heldCopy;
    LocalDate deadline;

    Reservation(Member member, CatalogItem title, LocalDate requestedOn) {
        this.member = member;
        this.title = title;
        this.requestedOn = requestedOn;
    }

    void markReady(ItemCopy copy, LocalDate today) {
        if (status != HoldStatus.WAITING || copy.title != title) {
            throw new IllegalStateException("Cannot assign this copy to this reservation");
        }
        heldCopy = copy;
        deadline = today.plusDays(3);
        status = HoldStatus.READY;
    }

    void fulfill() {
        if (status != HoldStatus.READY && status != HoldStatus.WAITING) {
            throw new IllegalStateException("Hold cannot be fulfilled");
        }
        status = HoldStatus.FULFILLED;
        heldCopy = null;
    }

    void expire() {
        if (status != HoldStatus.READY) throw new IllegalStateException("Hold is not ready");
        status = HoldStatus.EXPIRED;
        heldCopy = null;
        deadline = null;
    }
}

final class ReservationQueue {
    private final List<Reservation> entries = new ArrayList<>();

    void add(Reservation reservation) { entries.add(reservation); }

    Reservation nextWaiting() {
        return entries.stream().filter(r -> r.status == HoldStatus.WAITING)
            .findFirst().orElse(null);
    }
}

final class Member {
    final String id;
    private final List<Loan> loans = new ArrayList<>();
    private final List<Reservation> holds = new ArrayList<>();

    Member(String id) { this.id = id; }

    Loan borrow(ItemCopy copy, LocalDate today, LoanPolicy policy) {
        if (loans.stream().anyMatch(loan -> loan.isOverdue(today))) {
            throw new LibraryRuleException("Member has an overdue loan");
        }
        if (loans.stream().filter(loan -> loan.status() == LoanStatus.ACTIVE).count() >= 5) {
            throw new LibraryRuleException("Member already has five active loans");
        }
        if (loans.stream().anyMatch(loan ->
            loan.status() == LoanStatus.ACTIVE && loan.copy.title == copy.title)) {
            throw new LibraryRuleException("Member already has this title on loan");
        }

        for (var reservation : holds) {
            if (reservation.title != copy.title) continue;
            if (reservation.status == HoldStatus.READY) {
                var heldCopy = reservation.heldCopy;
                if (heldCopy == null || heldCopy == copy) continue;
                reservation.fulfill();
                copy.title.releaseCopy(heldCopy, today);
            } else if (reservation.status == HoldStatus.WAITING) {
                reservation.fulfill();
            }
        }
        copy.checkAvailableFor(this, today);
        var loan = new Loan(this, copy, today, policy.dueDateFor(copy, today));
        copy.checkOut(loan);
        loans.add(loan);
        return loan;
    }

    void checkCanReserve(CatalogItem title) {
        if (loans.stream().anyMatch(l -> l.status() == LoanStatus.ACTIVE && l.copy.title == title)) {
            throw new LibraryRuleException("Member already has this title on loan");
        }
        if (holds.stream().anyMatch(r -> r.title == title && r.status != HoldStatus.FULFILLED)) {
            throw new LibraryRuleException("Member already has a reservation for this title");
        }
    }

    void recordReservation(Reservation reservation) { holds.add(reservation); }
}

final class ItemCopy {
    final String id;
    final CatalogItem title;
    CopyStatus status = CopyStatus.AVAILABLE;
    Loan activeLoan;
    Reservation hold;

    ItemCopy(String id, CatalogItem title) {
        this.id = id;
        this.title = title;
    }

    void checkAvailableFor(Member member, LocalDate today) {
        if (status == CopyStatus.AVAILABLE) return;
        if (status == CopyStatus.ON_HOLD && hold.member == member && !today.isAfter(hold.deadline)) {
            return;
        }
        throw new LibraryRuleException("Copy is not available to this member");
    }

    void checkOut(Loan loan) {
        if (hold != null) hold.fulfill();
        hold = null;
        activeLoan = loan;
        status = CopyStatus.ON_LOAN;
    }

    Loan checkIn(Member member, LocalDate today) {
        if (status != CopyStatus.ON_LOAN || activeLoan.borrower != member) {
            throw new LibraryRuleException("Member does not hold the active loan for this copy");
        }
        Loan loan = activeLoan;
        loan.close(today);
        activeLoan = null;
        return loan;
    }

    void makeAvailable() {
        hold = null;
        status = CopyStatus.AVAILABLE;
    }

    void holdFor(Reservation reservation) {
        hold = reservation;
        status = CopyStatus.ON_HOLD;
    }
}

final class CatalogItem {
    final String id;
    final ItemType type;
    final List<ItemCopy> copies = new ArrayList<>();
    private final ReservationQueue queue = new ReservationQueue();

    CatalogItem(String id, ItemType type) {
        this.id = id;
        this.type = type;
    }

    void addCopy(ItemCopy copy) {
        copies.add(copy);
    }

    Reservation reserve(Member member, LocalDate today) {
        if (copies.isEmpty() || copies.stream().anyMatch(c -> c.status == CopyStatus.AVAILABLE)) {
            throw new LibraryRuleException("Title must have copies and none may be available");
        }
        member.checkCanReserve(this);
        var reservation = new Reservation(member, this, today);
        queue.add(reservation);
        member.recordReservation(reservation);
        return reservation;
    }

    Reservation releaseCopy(ItemCopy copy, LocalDate today) {
        var next = queue.nextWaiting();
        if (next == null) {
            copy.makeAvailable();
        } else {
            next.markReady(copy, today);
            copy.holdFor(next);
        }
        return next;
    }

    void expireHolds(LocalDate today, List<Reservation> reassigned) {
        for (var copy : copies) {
            if (copy.status != CopyStatus.ON_HOLD) continue;
            var hold = copy.hold;
            if (hold != null && hold.status == HoldStatus.READY &&
                today.isAfter(hold.deadline)) {
                hold.expire();
                copy.makeAvailable();
                var next = releaseCopy(copy, today);
                if (next != null) {
                    reassigned.add(next);
                }
            }
        }
    }
}

@FunctionalInterface
interface NotificationService {
    void holdReady(Member member, Reservation reservation);
}

final class CirculationController {
    private final Library library;
    private final LoanPolicy policy = new LoanPolicy();
    private final NotificationService notifications;

    CirculationController(Library library, NotificationService notifications) {
        this.library = library;
        this.notifications = notifications;
    }

    Loan borrowItem(String memberId, String copyId) {
        var today = library.today();
        for (var next : library.expireHolds(today)) {
            notifications.holdReady(next.member, next);
        }
        return library.member(memberId).borrow(library.copy(copyId), today, policy);
    }

    Loan returnItem(String memberId, String copyId) {
        var member = library.member(memberId);
        var copy = library.copy(copyId);
        var today = library.today();
        for (var next : library.expireHolds(today)) {
            notifications.holdReady(next.member, next);
        }
        var loan = copy.checkIn(member, today);
        var next = copy.title.releaseCopy(copy, today);
        if (next != null) notifications.holdReady(next.member, next);
        return loan;
    }
}

final class ReservationController {
    private final Library library;
    private final NotificationService notifications;

    ReservationController(Library library, NotificationService notifications) {
        this.library = library;
        this.notifications = notifications;
    }

    Reservation reserveItem(String memberId, String titleId) {
        var today = library.today();
        for (var next : library.expireHolds(today)) {
            notifications.holdReady(next.member, next);
        }
        return library.title(titleId).reserve(library.member(memberId), today);
    }
}

final class Library {
    private final Clock clock;
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<String, CatalogItem> titles = new LinkedHashMap<>();
    private final Map<String, ItemCopy> copies = new LinkedHashMap<>();
    final CirculationController circulation;
    final ReservationController reservations;

    Library(Clock clock, NotificationService notifications) {
        this.clock = Objects.requireNonNull(clock);
        circulation = new CirculationController(this, Objects.requireNonNull(notifications));
        reservations = new ReservationController(this, Objects.requireNonNull(notifications));
    }

    LocalDate today() { return LocalDate.now(clock); }
    Member member(String id) { return lookup(members, id, "member"); }
    CatalogItem title(String id) { return lookup(titles, id, "title"); }
    ItemCopy copy(String id) { return lookup(copies, id, "copy"); }

    void addMember(String id) { insert(members, id, new Member(id)); }
    void addTitle(String id, ItemType type) { insert(titles, id, new CatalogItem(id, Objects.requireNonNull(type))); }

    void addCopy(String titleId, String copyId) {
        var title = title(titleId);
        var copy = new ItemCopy(copyId, title);
        insert(copies, copyId, copy);
        title.addCopy(copy);
    }

    List<Reservation> expireHolds(LocalDate today) {
        var reassigned = new ArrayList<Reservation>();
        for (var title : titles.values()) {
            title.expireHolds(today, reassigned);
        }
        return reassigned;
    }

    private static <T> T lookup(Map<String, T> entries, String id, String kind) {
        T entry = entries.get(id);
        if (entry == null) throw new LibraryRuleException("Unknown " + kind + ": " + id);
        return entry;
    }

    private static <T> void insert(Map<String, T> entries, String id, T entry) {
        if (id == null || id.isBlank() || entries.putIfAbsent(id, entry) != null) {
            throw new IllegalArgumentException("Expected a unique, nonblank identifier: " + id);
        }
    }
}
