//! ISO 15765-4 (ISO-TP) reassembly of multi-line ELM327 CAN responses.
//! Port of iOS `ISO15765Parser`: every responding ECU gets its own bucket, so a second
//! ECU's First Frame cannot clobber another's in-flight message, and an out-of-order
//! Consecutive Frame invalidates only that ECU.

use crate::EcuPayload;

const HEADERLESS_ECU: &str = "";

/// Swift `CharacterSet.newlines`.
fn is_newline(c: char) -> bool {
    matches!(c, '\n'..='\r' | '\u{85}' | '\u{2028}' | '\u{2029}')
}

fn is_hex(token: &str) -> bool {
    !token.is_empty() && token.bytes().all(|b| b.is_ascii_hexdigit())
}

fn is_hex_byte(token: &str) -> bool {
    token.len() == 2 && is_hex(token)
}

pub fn clean_elm_response(raw: &str) -> String {
    let text = raw
        .replace('>', "")
        .replace('\r', "\n")
        .replace("SEARCHING...", "")
        .replace("BUS INIT...", "")
        .replace("STOPPED", "");
    text.trim()
        .split(is_newline)
        .filter(|line| !line.is_empty())
        .collect::<Vec<_>>()
        .join("\n")
}

#[derive(Default)]
struct Bucket {
    payload_hex: String,
    multi_frame_start: Option<usize>,
    multi_frame_hex_length: Option<usize>,
    expected_seq: Option<usize>,
    is_invalid: bool,
}

impl Bucket {
    fn add_frame(&mut self, hex_tokens: &[&str]) {
        if hex_tokens.is_empty() || !hex_tokens.iter().all(|t| is_hex_byte(t)) {
            self.is_invalid = true;
            return;
        }
        let first_byte = u8::from_str_radix(hex_tokens[0], 16).unwrap_or(0);
        let frame_type = first_byte >> 4;
        // Only CFs (or payload-free flow control) may follow an unfinished FF.
        if self.expected_seq.is_some() && frame_type != 2 && frame_type != 3 {
            self.is_invalid = true;
            return;
        }

        match frame_type {
            0 => {
                let length = usize::from(first_byte & 0x0F);
                if !(1..=7).contains(&length) || hex_tokens.len() < 1 + length {
                    self.is_invalid = true;
                    return;
                }
                self.payload_hex.push_str(&hex_tokens[1..=length].concat());
            }
            1 => {
                if hex_tokens.len() <= 2 {
                    self.is_invalid = true;
                    return;
                }
                let low = usize::from(u8::from_str_radix(hex_tokens[1], 16).unwrap_or(0));
                let total = (usize::from(first_byte & 0x0F) << 8) | low;
                if total <= hex_tokens.len() - 2 {
                    self.is_invalid = true;
                    return;
                }
                self.multi_frame_start = Some(self.payload_hex.len());
                self.multi_frame_hex_length = Some(total * 2);
                self.expected_seq = Some(1);
                self.payload_hex.push_str(&hex_tokens[2..].concat());
            }
            2 => {
                let (Some(expected), Some(start), Some(length)) = (
                    self.expected_seq,
                    self.multi_frame_start,
                    self.multi_frame_hex_length,
                ) else {
                    self.is_invalid = true;
                    return;
                };
                if usize::from(first_byte & 0x0F) != expected & 0x0F || hex_tokens.len() <= 1 {
                    self.is_invalid = true;
                    return;
                }
                self.expected_seq = Some(expected + 1);
                self.payload_hex.push_str(&hex_tokens[1..].concat());
                if self.payload_hex.len() >= start + length {
                    // Trim final-frame padding now, so a later message cannot fill a gap.
                    self.payload_hex.truncate(start + length);
                    self.multi_frame_start = None;
                    self.multi_frame_hex_length = None;
                    self.expected_seq = None;
                }
            }
            3 => {} // Flow control carries no payload.
            _ => self.payload_hex.push_str(&hex_tokens.concat()),
        }
    }
}

pub fn assemble_payloads(raw: &str) -> Vec<EcuPayload> {
    let clean = clean_elm_response(raw);
    let mut buckets: Vec<(String, Bucket)> = Vec::new();

    for line in clean.split(is_newline) {
        let tokens: Vec<&str> = line.split_whitespace().collect();
        let Some(&first) = tokens.first() else {
            continue;
        };

        // 11-bit (7E8 ...), 29-bit as four tokens (18 DA F1 59 ...), or 29-bit as one
        // token, which is what `AT CAF 0` yields (VW MEB's 17FE007B).
        let (ecu, hex_tokens) = if tokens.len() >= 4
            && (first == "18" || first == "19")
            && tokens[1..4].iter().all(|t| is_hex_byte(t))
        {
            (tokens[..4].concat().to_uppercase(), &tokens[4..])
        } else if (first.len() == 3 || first.len() == 8) && is_hex(first) {
            (first.to_uppercase(), &tokens[1..])
        } else {
            (HEADERLESS_ECU.to_string(), &tokens[..])
        };

        // Headerless non-hex lines are adapter chatter, not CAN frames.
        if ecu == HEADERLESS_ECU
            && hex_tokens
                .first()
                .is_some_and(|t| !(t.len() <= 2 && is_hex(t)))
        {
            continue;
        }

        let index = match buckets.iter().position(|(key, _)| *key == ecu) {
            Some(index) => index,
            None => {
                buckets.push((ecu, Bucket::default()));
                buckets.len() - 1
            }
        };
        let bucket = &mut buckets[index].1;
        if !bucket.is_invalid {
            bucket.add_frame(hex_tokens);
        }
    }

    buckets
        .into_iter()
        .filter(|(_, b)| !b.is_invalid && b.expected_seq.is_none() && !b.payload_hex.is_empty())
        .map(|(ecu, b)| EcuPayload {
            ecu,
            payload: b.payload_hex,
        })
        .collect()
}

pub fn hex_bytes(hex: &str) -> Vec<u8> {
    let clean: Vec<char> = hex
        .chars()
        .filter(|c| !matches!(c, ' ' | '\r' | '\n'))
        .collect();
    if !clean.len().is_multiple_of(2) {
        return Vec::new();
    }
    clean
        .chunks(2)
        .map(|pair| u8::from_str_radix(&pair.iter().collect::<String>(), 16).ok())
        .collect::<Option<Vec<u8>>>()
        .unwrap_or_default()
}

pub fn hex_bytes_after(hex: &str, marker: &str) -> Option<Vec<u8>> {
    let chars: Vec<char> = hex.chars().collect();
    let marker: Vec<char> = marker.chars().collect();
    // The marker must start on a byte boundary: a plain substring search would match
    // "62F190" inside "A62F190B" at half a byte and shift every value by one byte.
    let mut index = 0;
    while index + marker.len() <= chars.len() {
        if chars[index..].starts_with(&marker) {
            let suffix: Vec<char> = chars[index + marker.len()..]
                .iter()
                .filter(|c| !c.is_whitespace())
                .copied()
                .collect();
            let even: String = suffix[..suffix.len() - suffix.len() % 2].iter().collect();
            // A trailing odd digit is dropped; any non-hex pair yields no bytes at all.
            return Some(hex_bytes(&even));
        }
        index += 2;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn multi_frame_with_padding() {
        let raw = "7E8 10 0B 62 01 01 AA BB\r7E8 21 CC DD EE FF 11 22 33\r\r>";
        let out = assemble_payloads(raw);
        assert_eq!(out.len(), 1);
        assert_eq!(out[0].ecu, "7E8");
        assert_eq!(out[0].payload, "620101AABBCCDDEEFF1122");
    }

    #[test]
    fn marker_on_byte_boundary_only() {
        assert_eq!(hex_bytes_after("A62F190B1", "62F190"), None);
        assert_eq!(hex_bytes_after("62F190ABC", "62F190"), Some(vec![0xAB]));
    }
}
