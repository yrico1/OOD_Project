# Library circulation demo

In-memory Java reference implementation for three core circulation flows: borrow a copy, return a copy, and reserve a title when all its copies are unavailable.

## Run

Use Java 17 or newer and a POSIX shell. No external dependencies.

```sh
./run.sh demo
./run.sh test
```

The demo checks out a book, queues a second member, returns the copy, then checks it out to the member who received the hold. The tests drive the same controllers and check FIFO placement and notification, pickup deadlines, invalid operations, per-copy checkout, lending limits and due dates, and overdue/late return behavior. The compiler uses a temporary output directory and removes it on exit.

## From design to code

| Scenario | Entry point | Responsibility |
| --- | --- | --- |
| Borrow | `CirculationController.borrowItem(memberId, copyId)` | `Member.borrow` enforces borrowing limits; `ItemCopy` checks availability and consumes a ready hold; `LoanPolicy` sets the due date. |
| Return | `CirculationController.returnItem(memberId, copyId)` | `ItemCopy.checkIn` closes the matching loan; `CatalogItem.releaseCopy` assigns the next hold or makes the copy available. The controller calls the notifier. |
| Reserve | `ReservationController.reserveItem(memberId, titleId)` | `CatalogItem.reserve` checks title availability; `Member` checks duplicate or conflicting activity; `ReservationQueue` preserves arrival order. |

A catalog title and a physical copy have different identifiers. A reservation queues for a title and is assigned a specific copy after a return. Only the holder can borrow that copy by its pickup deadline.

This is a single-process demonstration using fixture data and a notification callback. Authentication, persistence, UI, catalog search, and hold cancellation are not implemented. Holds remain available through their pickup deadline day and are expired and reassigned the next time a circulation or reservation operation runs on or after the following day.
