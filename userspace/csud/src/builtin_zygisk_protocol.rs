// SPDX-License-Identifier: GPL-3.0-only
//! Narrow, fixed-size manager configuration protocol. It never carries code or paths.

pub const PROTOCOL_VERSION: u8 = 1;
pub const REQUEST_SIZE: usize = 4;
pub const RESPONSE_SIZE: usize = 5;
pub const STATUS_OK: u8 = 0;
pub const STATUS_INVALID: u8 = 1;
pub const STATUS_UNAVAILABLE: u8 = 2;
pub const STATUS_IO: u8 = 3;

/// Largest detail blob one reply may carry. The runtime status file is a few
/// hundred bytes; the cap only exists so a corrupted file can't stall the
/// manager's single fixed read.
pub const MAX_DETAIL: usize = 8192;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Config {
    pub enabled: bool,
    pub lsplt: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Request {
    Read,
    SetEnabled(bool),
    SetCompatibility(bool),
    /// Read-only: the daemon answers with the runtime status file instead of the
    /// five-byte state. The settings screen needs the module list, which lives in
    /// that file and is not derivable from the fixed reply.
    ReadDetail,
    /// Read-only: everything the daemon can see about *why* the engine is or is
    /// not running — which provider module is in the way, whether Magisk is
    /// present, whether this boot already tried and failed, and what the engine
    /// will actually read. `ReadDetail` cannot answer any of it: those facts are
    /// computed here, not written by the engine.
    ///
    /// The operation number is appended without a protocol version bump. An older
    /// daemon answers STATUS_INVALID, which the manager already renders as "this
    /// daemon predates the query", and a version bump would instead make every
    /// other request fail until csud is replaced on the device.
    ReadDiagnostics,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Runtime {
    Off = 0,
    Pending = 1,
    MonitorReady = 2,
    LoaderReported = 3,
    Conflict = 4,
    Skipped = 5,
    Failed = 6,
}

impl Request {
    pub const fn decode(bytes: [u8; REQUEST_SIZE]) -> Option<Self> {
        match bytes {
            [PROTOCOL_VERSION, 0, 0, 0] => Some(Self::Read),
            [PROTOCOL_VERSION, 1, value @ (0 | 1), 0] => Some(Self::SetEnabled(value == 1)),
            [PROTOCOL_VERSION, 2, value @ (0 | 1), 0] => Some(Self::SetCompatibility(value == 1)),
            [PROTOCOL_VERSION, 3, 0, 0] => Some(Self::ReadDetail),
            [PROTOCOL_VERSION, 4, 0, 0] => Some(Self::ReadDiagnostics),
            _ => None,
        }
    }
}

impl Config {
    pub const fn encode(self) -> [u8; 4] {
        [b'Z', PROTOCOL_VERSION, self.enabled as u8, self.lsplt as u8]
    }

    pub const fn decode(bytes: [u8; 4]) -> Option<Self> {
        match bytes {
            [b'Z', PROTOCOL_VERSION, enabled @ (0 | 1), lsplt @ (0 | 1)] => Some(Self {
                enabled: enabled == 1,
                lsplt: lsplt == 1,
            }),
            _ => None,
        }
    }

    pub const fn apply(self, request: Request) -> Option<Self> {
        match request {
            Request::Read => Some(self),
            Request::SetEnabled(enabled) => Some(Self { enabled, ..self }),
            Request::SetCompatibility(lsplt) if self.enabled => Some(Self { lsplt, ..self }),
            Request::SetCompatibility(_) => None,
            // A read never changes the stored configuration.
            Request::ReadDetail => None,
            Request::ReadDiagnostics => None,
        }
    }
}

pub const fn peer_matches_manager(uid: u32, appid: u32) -> bool {
    appid >= 10_000 && appid < 100_000 && uid % 100_000 == appid
}

pub const fn response(status: u8, desired: Config, runtime: Runtime) -> [u8; RESPONSE_SIZE] {
    [
        status,
        PROTOCOL_VERSION,
        desired.enabled as u8,
        desired.lsplt as u8,
        runtime as u8,
    ]
}

/// Header of a `ReadDetail` reply: status, protocol version, payload length as
/// little-endian u16, then an unused byte. The payload follows immediately.
pub const fn detail_header(status: u8, len: usize) -> [u8; RESPONSE_SIZE] {
    [
        status,
        PROTOCOL_VERSION,
        (len & 0xff) as u8,
        ((len >> 8) & 0xff) as u8,
        0,
    ]
}

/// Payload length carried by a `detail_header`, clamped to `MAX_DETAIL`.
pub const fn detail_len(header: [u8; RESPONSE_SIZE]) -> usize {
    let len = header[2] as usize | ((header[3] as usize) << 8);
    if len > MAX_DETAIL { MAX_DETAIL } else { len }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fixed_protocol_rejects_unknown_versions_reserved_bits_and_values() {
        assert_eq!(Request::decode([1, 0, 0, 0]), Some(Request::Read));
        assert_eq!(
            Request::decode([1, 1, 1, 0]),
            Some(Request::SetEnabled(true))
        );
        assert_eq!(
            Request::decode([1, 2, 0, 0]),
            Some(Request::SetCompatibility(false))
        );
        for bad in [
            [0, 1, 1, 0],
            [1, 1, 2, 0],
            [1, 1, 1, 1],
            [1, 3, 1, 0],
            [1, 0, 1, 0],
        ] {
            assert!(Request::decode(bad).is_none());
        }
    }

    #[test]
    fn default_off_and_config_round_trip() {
        assert!(!Config::default().enabled);
        for enabled in [false, true] {
            for lsplt in [false, true] {
                let config = Config { enabled, lsplt };
                assert_eq!(Config::decode(config.encode()), Some(config));
            }
        }
        assert!(Config::decode([b'Z', 1, 9, 0]).is_none());
    }

    #[test]
    fn configuration_cannot_change_while_disabled() {
        let mut config = Config::default();
        assert!(config.apply(Request::SetCompatibility(true)).is_none());
        config = config.apply(Request::SetEnabled(true)).unwrap();
        assert!(config.apply(Request::SetCompatibility(true)).unwrap().lsplt);
    }

    #[test]
    fn authenticates_user_scoped_manager_and_rejects_sentinels() {
        assert!(peer_matches_manager(10_435, 10_435));
        assert!(peer_matches_manager(1_010_435, 10_435));
        assert!(!peer_matches_manager(10_436, 10_435));
        assert!(!peer_matches_manager(0, 0));
        assert!(!peer_matches_manager(2000, 2000));
        assert!(!peer_matches_manager(10_435, u32::MAX));
    }

    #[test]
    fn requested_enabled_is_not_observed_running() {
        let desired = Config {
            enabled: true,
            lsplt: false,
        };
        assert_eq!(
            response(STATUS_OK, desired, Runtime::Pending),
            [0, 1, 1, 0, 1]
        );
        for state in [
            Runtime::Off,
            Runtime::MonitorReady,
            Runtime::LoaderReported,
            Runtime::Conflict,
            Runtime::Skipped,
            Runtime::Failed,
        ] {
            assert_ne!(
                response(STATUS_OK, desired, state)[4],
                Runtime::Pending as u8
            );
        }
        assert_eq!([STATUS_INVALID, STATUS_UNAVAILABLE, STATUS_IO], [1, 2, 3]);
        assert_eq!(RESPONSE_SIZE, 5);
    }

    #[test]
    fn detail_request_is_read_only_and_length_prefixed() {
        assert_eq!(Request::decode([1, 3, 0, 0]), Some(Request::ReadDetail));
        assert_eq!(
            Request::decode([1, 4, 0, 0]),
            Some(Request::ReadDiagnostics)
        );
        for bad in [[1, 4, 1, 0], [1, 4, 0, 1], [2, 4, 0, 0]] {
            assert!(Request::decode(bad).is_none());
        }
        // Both read-only requests never rewrite the stored configuration.
        for request in [Request::ReadDetail, Request::ReadDiagnostics] {
            assert!(
                Config {
                    enabled: true,
                    lsplt: false
                }
                .apply(request)
                .is_none()
            );
        }
        assert_eq!(detail_header(STATUS_OK, 0x0123), [0, 1, 0x23, 0x01, 0]);
        assert_eq!(detail_len([0, 1, 0x23, 0x01, 0]), 0x0123);
        // A header can never ask for more than the daemon is allowed to send.
        assert_eq!(detail_len([0, 1, 0xff, 0xff, 0]), MAX_DETAIL);
    }
}
