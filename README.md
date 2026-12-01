# ReliefLink — Disaster Response & Relief Coordination Network

Java Network Programming, Assignment 02 (5 members).
ReliefLink is a **simulated** disaster response platform. Residents report incidents and request supplies, a coordinator triages and assigns rescue teams, rescue teams accept and update progress, a relief center reserves and dispatches stock, and live dashboards show every change as it happens.
It is a university simulation, not a real emergency service.

Pure Java 17 + Swing. **No external libraries.**

---

## 1. Requirements

* **JDK 17 or newer.** On this machine that is JDK 19 at `C:\Program Files\Java`.
  The `java` on PATH is an old **Java 8** JRE, which cannot run this project. The scripts find the JDK for you: they use `JAVA_HOME` if it is set, otherwise `C:\Program Files\Java`.
* Windows: use the `.bat` scripts. Git Bash, Linux or macOS: use `./build.sh`.

## 2. Build, test and run

```bat
build.bat                 :: compiles to out\relieflink.jar
test.bat                  :: builds + runs the 40-check end-to-end test (ports 6000-6443)

run.bat server            :: 1) start the central server first
run.bat resident          :: Member 1  Resident portal          (RES-001)
run.bat rescue            :: Member 2  Rescue team              (TEAM-A)
run.bat rescue localhost TEAM-B
run.bat coordinator       :: Member 3  Coordinator console (TLS) login: coordinator / relief123
run.bat center            :: Member 4  Relief center RC-GALLE
run.bat board             :: Member 5  Live NIO board (open two of them)
run.bat concurrency local :: Member 4  in-memory race demo (no server needed)
run.bat concurrency       :: Member 4  network race demo against the running server
run.bat                   :: launcher window with a button for every app
run.bat all               :: EVERYTHING in one window: server + every app as tabs
```

**All-in-one mode** (`run.bat all`) starts the server inside the window, unless one is already running on this machine, and shows Resident, TEAM-A, TEAM-B, Coordinator, Relief center and a Live board as tabs. The buttons at the top add more residents, teams or boards. Every tab is still a real network client using TCP, TLS, UDP and NIO, so all of the networking still happens. Only the windows are merged. Use the separate apps when you demo across several laptops.

On Git Bash, run `./build.sh test` and then `java -jar out/relieflink.jar <mode>` using the JDK's `java`.

### Several laptops on the same Wi-Fi
1. Start `run.bat server` on one laptop. The console prints its LAN IP, e.g. `host = 192.168.1.20`.
2. On the other laptops, pass that host: `run.bat resident 192.168.1.20`, `run.bat coordinator 192.168.1.20`, and so on.
3. Allow Java through Windows Firewall on the server laptop. The ports are TCP 5000, 5001 and 5443, and UDP 5002.
4. Every laptop must have the **same `certs/` folder**, because the coordinator only trusts the server's certificate. The folder is in the repo, so a `git pull` is enough.

## 3. Architecture

```
 Resident app ──TCP 5000──┐                              ┌──UDP──> Rescue team / Coordinator / Center
 Rescue app ────TCP 5000──┤      ReliefServer            │         (urgent alerts, ACK + retry)
 Center app ────TCP 5000──┼──> RequestProcessor ──> member handlers ──> ReliefState (one lock)
 Coordinator ───TLS 5443──┘          │                  │  └─ InventoryService (ReentrantLock)
                                     │                  │  └─ FulfillmentService (ExecutorService)
 Live boards <──NIO TCP 5001── EventHub (Selector) <────┘  every change -> event
```

| Channel | Port | Used for | Reliability |
|---|---|---|---|
| TCP (`ServerSocket`, thread pool) | 5000 | incidents, supply requests, team accept/progress, stock | reliable: the **source of truth** |
| TLS (`SSLServerSocket`) | 5443 | coordinator login + privileged actions | reliable + encrypted + role check |
| UDP (`DatagramSocket`) | 5002 | urgent alerts, assignment offers, shortage alerts | best-effort, ACK + 3 retries; data always re-fetchable over TCP |
| NIO (`Selector`) | 5001 | live state push to every dashboard | reliable (TCP), single thread for all clients |

**Message format:** one line per message, URL-encoded key=value pairs, with explicit `\n` framing. Example:
`type=INCIDENT_CREATE&reqId=R-1&residentId=RES-001&incidentType=FLOOD&location=Galle&severity=CRITICAL&people=4`.
The same format is used on all four channels (`member1_resident/Message.java`, constants in `shared/Protocol.java`).

## 4. Who owns what

The code is **divided by member**. Each package is one member's full slice: client UI, network code, server handler and business rules. Every file has an `// OWNER:` line. **See [CONTRIBUTIONS.md](CONTRIBUTIONS.md) for the file-by-file breakdown.**

| Member | Package | Java networking concepts |
|---|---|---|
| **1 – Resident portal & incident intake** | `member1_resident` | `Socket`, `ServerSocket`, streams, `InetAddress`, message format, validation |
| **2 – Rescue team dispatch & alerts** | `member2_rescue` | `DatagramSocket`, `DatagramPacket`, ACK/retry, TCP fallback |
| **3 – Coordinator console & secure actions** | `member3_coordinator` | `SSLServerSocket`, `SSLSocket`, `SSLContext`, role authorization |
| **4 – Relief inventory & concurrent fulfillment** | `member4_inventory` | `ExecutorService`, `ReentrantLock`, `synchronized`, `FileChannel` |
| **5 – Real-time event hub & NIO dashboard** | `member5_livehub` | `Selector`, `ServerSocketChannel`, `SocketChannel`, `ByteBuffer` |
| Shared integration | `shared` | `ReliefServer` wiring, `ReliefState` (single lock), `RequestProcessor` router, `Protocol` |

## 5. 10-minute evaluation script (five 2-minute segments)

Before you start: run `run.bat server`, then open one window of each app plus **two** live boards.

1. **Member 1 – Resident reports a flood.** In the Resident portal, report FLOOD, Galle, CRITICAL, 4 people, then click *Report incident*. A dialog shows **"INC-001 received"**, and the log shows the reqId. The live boards show INC-001 straight away. Also request 10 WATER. Code: `ResidentApp`, `RequestClient.send`, `TcpRequestServer`, `IntakeService`.
2. **Member 2 – Team receives the alert and accepts.** TEAM-A's window beeps and the alert list shows *"Urgent FLOOD incident INC-001"* (UDP). Once the coordinator assigns the team (segment 3), the offer appears. Click **Accept**, then **En route**, **In progress** and **Resolved**. Code: `UdpAlertReceiver` (ACK + duplicate filter), `UdpAlertService` (retry), `DispatchService`, the 5-second TCP poll in `RescueTeamApp`.
3. **Member 3 – Coordinator assigns over TLS.** Log in as `coordinator / relief123`. The header shows **TLSv1.3 / TLS_AES_256_GCM_SHA384**. Select INC-001, *Verify / set priority*, choose TEAM-A and click *Assign team*. Select the supply request and click *Approve supply*. To show authorization, log in again as `viewer / view123`: the server answers **FORBIDDEN** to the same click. Code: `SecureCoordinatorServer`, `AuthService.requireCoordinator`, `CoordinatorHandler`, `AuthService`.
4. **Member 4 – Competing supply requests.** Have two residents request 10 WATER each (stock is 15), and approve both. In the Relief center, click **"Reserve ALL approved concurrently"**. The log shows two `fulfillment-N` threads, and exactly one request succeeds. Stock reads 5 and never goes negative. A **LOW STOCK** alert arrives over UDP (threshold 8). Then click *Dispatched* and *Delivered*. Also run `run.bat concurrency local`, which ends in `PASS: stock never went negative`. Code: `InventoryService.reserve`, `FulfillmentService.reserveSupply`.
5. **Member 5 – Live dashboards.** Two Live Boards are open. Any change from the other apps updates **both** boards at once, and the server console shows one `nio-event-hub` thread serving every client. Stop the server: the boards turn red and show *reconnecting*. Start it again and they reconnect and reload. Code: `EventHub.run` (select loop), `read` (ByteBuffer framing), `LiveFeedClient`.

## 6. Testing checklist (from the proposal)

| Test | How |
|---|---|
| Multiple clients | `test.bat` (4 TCP clients, 2 NIO, 3 TLS sessions); or open several windows |
| Dropped UDP packets | `set RELIEFLINK_OPTS=-Drelieflink.udp.dropRate=0.6` then `run.bat server`. The server log shows *simulated packet loss* and retries. A rescue team still finds its offer through the TCP poll (*"discovered by TCP poll"*) |
| Duplicate assignment | automated in `test.bat` (same team, busy team, duplicate accept, wrong team accepting) |
| Insufficient stock | automated (2×10 water from 15; 6×4 medicine from 10 → exactly 2 succeed) |
| Simultaneous requests | `CountDownLatch` start gates in `test.bat` and `ConcurrencyDemo` |
| TLS handshake | protocol and cipher are logged by the server and shown in the Coordinator header; plain-TCP LOGIN and ASSIGN are refused |
| Disconnect / reconnect | close a board or restart the server: `LiveFeedClient` reconnects every 2 s; `RequestClient` reconnects on the next request |
| NIO broadcast | automated: two boards with different topic subscriptions |

## 7. Demo data and accounts

* Teams: `TEAM-A` (Alpha Boat Rescue) and `TEAM-B` (Bravo Medical Unit). Each is OFFLINE until its app registers. You can also register any new team ID.
* Stock at `RC-GALLE`: WATER 15 (low below 8), FOOD 20 (low below 8), MEDICINE 10 (low below 4).
* Coordinator logins: `coordinator / relief123` (full rights) and `viewer / view123` (no rights).
* TLS: `certs/server-keystore.p12` and `certs/client-truststore.p12` use the password `relieflink`. If they are missing, the server regenerates them with `keytool`. **They are demo-only. Never use them for anything real.**

## 8. Lifecycles

* Incident: `PENDING → VERIFIED → ASSIGNED (offered) → ACCEPTED → EN_ROUTE → IN_PROGRESS → RESOLVED → CLOSED`. A rejected offer goes back to `VERIFIED`.
* Supply request: `PENDING → APPROVED → RESERVING → RESERVED → DISPATCHED → DELIVERED`, or `PENDING → REJECTED`.
* Team: `OFFLINE → AVAILABLE ⇄ BUSY`. A team becomes BUSY when it accepts an assignment and AVAILABLE again when it resolves it.

Server log: `logs/relieflink-server.log`, written with an NIO `FileChannel`.
