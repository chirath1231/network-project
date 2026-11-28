# ReliefLink — Member Contributions

Every source file belongs to **one** member. The package name says who owns it, and the second line of each file says so too:

```java
package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)
```

Each member owns a full vertical slice, not just one theory topic:

**client UI → network code → server request handler → business rules**

```
src/main/java/com/relieflink/
├── member1_resident/     Member 1  Resident Portal & Incident Intake      ~980 lines
├── member2_rescue/       Member 2  Rescue Team Dispatch & Alerts          ~810 lines
├── member3_coordinator/  Member 3  Coordinator Console & Secure Actions   ~810 lines
├── member4_inventory/    Member 4  Relief Inventory & Concurrent Fulfillment ~840 lines
├── member5_livehub/      Member 5  Real-Time Event Hub & NIO Dashboard    ~820 lines
├── shared/               Integration layer (everyone, agreed on Day 1)    ~500 lines
└── Launcher.java         Entry point
```

---

## Member 1 — Resident Portal & Incident Intake
**Concepts:** TCP `Socket` / `ServerSocket`, input/output streams, `InetAddress`, message format design, field validation

| File | Layer | What it does |
|---|---|---|
| `ResidentApp.java` | Client UI | Incident form, supply-request form, "My requests" tracking tables |
| `RequestClient.java` | Client network | Blocking TCP request/response client. Resolves the host with `InetAddress.getByName`. Reused by the other members' apps |
| `NetUtil.java` | Client network | Host lookup (`localhost -> 127.0.0.1`) and LAN IP listing |
| `Message.java` | Protocol | Line-based, URL-encoded message format used on every channel |
| `TcpRequestServer.java` | Server network | `ServerSocket` accept loop; hands each `Socket` to the thread pool |
| `ClientHandler.java` | Server network | Reads a line, processes it, writes the reply. Serves both TCP and TLS sockets |
| `ResidentHandler.java` | Server handler | `INCIDENT_CREATE`, `SUPPLY_REQUEST`, `MY_REQUESTS` |
| `IntakeService.java` | Business rules | Validates input, assigns `INC-001` / `SUP-001`, raises the urgent alert |
| `Validation.java` | Business rules | Server-side checks on IDs, text, number ranges and enum values |
| `Incident.java`, `SupplyRequest.java` | Data model | Entities with their status lifecycles |

**Demo (2 min):** submit a flood report and a supply request → show the **"INC-001 received"** acknowledgement and the request IDs.

## Member 2 — Rescue Team Dispatch & Alerts
**Concepts:** UDP `DatagramSocket` / `DatagramPacket`, ACK + retry, TCP as the source of truth, `InetAddress`

| File | Layer | What it does |
|---|---|---|
| `RescueTeamApp.java` | Client UI | Available/Busy buttons, alert list, Accept/Reject, En route / In progress / Resolved. Polls TCP every 5 s as a fallback |
| `UdpAlertReceiver.java` | Client network | Binds a UDP port, receives alerts, sends `ALERT_ACK`, drops duplicate alerts |
| `UdpAlertService.java` | Server network | Sends alert datagrams to one team or a whole group. Retries 3× if no ACK arrives. Can simulate packet loss |
| `RescueHandler.java` | Server handler | `TEAM_REGISTER`, `TEAM_AVAILABLE`, `MY_ASSIGNMENT`, `ASSIGNMENT_ACCEPT/REJECT`, `INCIDENT_STATUS`, `ALERT_REGISTER` |
| `DispatchService.java` | Business rules | Accept/reject an offer. Progress can only move forward. Rejects duplicate accepts |
| `RescueTeam.java` | Data model | Team with availability, offered incident and current incident |

**Demo (2 min):** set the team Available → receive the urgent alert → accept the assignment → update its status.

## Member 3 — Coordinator Console & Secure Actions
**Concepts:** `SSLServerSocket`, `SSLSocket`, `SSLContext`, keystore/truststore (JSSE), TLS handshake, authentication vs authorization

| File | Layer | What it does |
|---|---|---|
| `CoordinatorApp.java` | Client UI | Login dialog. Console with live tables, Verify/Priority, Assign, Close, Approve/Reject. Shows the TLS version and cipher |
| `TlsConfig.java` | Security | Builds `SSLContext` for server and client. Generates the demo certificates with `keytool` |
| `SecureCoordinatorServer.java` | Server network | Separate TLS endpoint on port 5443. Logs the handshake protocol and cipher |
| `AuthService.java` | Security | Salted SHA-256 login. `requireCoordinator()` checks both TLS **and** the user's role |
| `CoordinatorHandler.java` | Server handler | `LOGIN`, `SNAPSHOT`, `INCIDENT_PRIORITY`, `ASSIGN_TEAM`, `INCIDENT_CLOSE`, `SUPPLY_APPROVE/REJECT` |
| `CoordinationService.java` | Business rules | Triage, assign/reassign (blocks duplicate assignment), close, approve |

**Demo (2 min):** show the secure connection (TLSv1.3) → approve a request → assign a team. Then log in as `viewer` and show the server answer **FORBIDDEN**.

## Member 4 — Relief Inventory & Concurrent Fulfillment
**Concepts:** `ExecutorService`, `ReentrantLock`, `synchronized`, `Future`, `CountDownLatch`, NIO `FileChannel` (log)

| File | Layer | What it does |
|---|---|---|
| `ReliefCenterApp.java` | Client UI | Stock and request tables, Reserve, "Reserve ALL approved concurrently", Dispatched/Delivered, Restock |
| `InventoryService.java` | Concurrency | Check-and-subtract of stock done atomically under a `ReentrantLock`; low-stock alert |
| `FulfillmentService.java` | Concurrency | Reservations run on a thread pool. Three-step reserve, so the two locks are never held at the same time. Handles dispatch and delivery |
| `InventoryHandler.java` | Server handler | `INVENTORY_LIST`, `SUPPLY_LIST`, `STOCK_RESERVE(_BATCH)`, `SUPPLY_STATUS`, `STOCK_ADD` |
| `ConcurrencyDemo.java` | Test/demo | 10 threads race for 15 units → prints `PASS: stock never went negative` |
| `EventLog.java` | NIO file I/O | Server audit log written with `FileChannel` |

**Demo (2 min):** two competing requests for limited stock → exactly one succeeds, stock never goes negative, and a shortage alert fires.

## Member 5 — Real-Time Event Hub & NIO Dashboard
**Concepts:** `Selector`, `ServerSocketChannel`, `SocketChannel`, `ByteBuffer`, non-blocking I/O, message framing, reconnect

| File | Layer | What it does |
|---|---|---|
| `EventHub.java` | Server network | One thread and one `Selector` for every dashboard. Handles accept, read and write; splits messages on newlines; subscriptions by topic; sends a snapshot when a dashboard joins |
| `LiveFeedClient.java` | Client network | Non-blocking `SocketChannel` client. Reconnects every 2 s automatically. Used by every app for live updates |
| `LiveBoardApp.java` | Client UI | Read-only live board showing incidents, teams, supplies, stock, plus an event ticker |
| `EntityTableModel.java` | Client UI | Updates a table row by ID, so screens refresh without pressing Refresh |
| `Ui.java` | Client UI | Shared Swing helpers: background network calls, status colours, log panel, forms |

**Demo (2 min):** connect two dashboards → change something from another client → both update live. Stop the server → the boards reconnect.

## Shared — integration layer (all members)
Agreed on Day 1 and maintained together. **Member 5 leads integration.**

| File | What it does |
|---|---|
| `Protocol.java` | Ports and message-type constants that every member uses |
| `ReliefState.java` | Single source of truth (incidents, teams, supplies) and the **one lock** that every member's service synchronizes on |
| `RequestHandler.java` | Interface that each member's handler implements |
| `RequestProcessor.java` | Routes each message type to the handler that owns it |
| `ReliefServer.java` | Wires every member's service and handler together; starts the TCP, UDP, TLS and NIO endpoints |
| `Notifier.java` | How business logic sends events to the NIO hub and alerts over UDP |
| `Session.java`, `ReliefException.java` | Per-connection state; the error type |
| `../Launcher.java` | One entry point that starts any app |
| `src/test/.../EndToEndTest.java` | 40-check end-to-end test (testing is shared) |

### How the pieces connect (one request)
```
ResidentApp ──RequestClient(TCP)──> TcpRequestServer ─> ClientHandler ─> RequestProcessor
  (M1)            (M1)                   (M1)              (M1)          (shared router)
                                                                               │
          ResidentHandler (M1) ─> IntakeService (M1) ─> ReliefState (shared lock)
                                                             │
                     Notifier ──> EventHub (M5, NIO) ──> every LiveFeedClient (M5)
                              └─> UdpAlertService (M2, UDP) ──> UdpAlertReceiver (M2)
```
