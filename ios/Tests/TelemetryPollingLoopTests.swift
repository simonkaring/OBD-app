import XCTest
@testable import VoltLinkEngine

@MainActor
final class TelemetryPollingLoopTests: XCTestCase {
    func testFailedRouteGroupRemainsBlockedAcrossCyclesAndOtherGroupPolls() async {
        let loop = TelemetryPollingLoop()
        var sent: [String] = []
        loop.commands = {
            ["AT CRA 5A4", "AT SH 624", "22010A", "AT CRA 7EA", "AT SH 7E2", "222001"]
        }
        loop.isConnected = { true }
        loop.send = { command in
            sent.append(command)
            return .success(command == "AT CRA 5A4" ? "?" : "OK")
        }
        loop.handleControl = { command, result in
            guard command != "AT CRA 5A4", case .success("OK") = result else { return false }
            return true
        }
        loop.handleRead = { _, _ in true }
        loop.successDelay = .zero
        loop.missDelay = .zero

        loop.start()
        let deadline = ContinuousClock.now + .seconds(2)
        while sent.filter({ $0 == "222001" }).count < 2 && ContinuousClock.now < deadline {
            await Task.yield()
        }
        loop.stop()

        XCTAssertFalse(sent.contains("22010A"))
        XCTAssertGreaterThanOrEqual(sent.filter { $0 == "222001" }.count, 2)
    }

    func testRestartStartsAtFirstCommand() async {
        let loop = TelemetryPollingLoop()
        var sent: [String] = []
        loop.commands = { ["FIRST", "SECOND"] }
        loop.isConnected = { true }
        loop.send = { command in sent.append(command); return .success("OK") }
        loop.handleRead = { _, _ in true }
        loop.successDelay = .seconds(60)

        loop.start()
        let deadline = ContinuousClock.now + .seconds(2)
        while sent.isEmpty && ContinuousClock.now < deadline { await Task.yield() }
        loop.stop()
        loop.start()
        while sent.count < 2 && ContinuousClock.now < deadline { await Task.yield() }
        XCTAssertTrue(loop.isRunning)
        loop.stop()

        XCTAssertEqual(sent, ["FIRST", "FIRST"])
    }
}
