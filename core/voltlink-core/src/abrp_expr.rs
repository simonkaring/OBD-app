//! ABRP (A Better Routeplanner) PID equation evaluator. Port of the iOS
//! `ABRPGenericVehicleProfile.evaluate`: bytes are addressed by spreadsheet-column
//! letter (`A` = byte 0, `AA` = byte 26), with `Signed()`, `{token:bit}`, `INT16(hi:lo)`
//! and `<<n` shorthands, then the remaining arithmetic is parsed. Malformed input yields
//! `None`, never a panic, so a bad community profile cannot crash a drive.

/// A..Z (case-insensitive) = 0..25, AA..AZ = 26..51, BA.. = 52.. (spreadsheet columns).
pub fn byte_index(token: &str) -> Option<usize> {
    let columns: Vec<usize> = token
        .bytes()
        .map(|b| {
            b.is_ascii_alphabetic()
                .then(|| usize::from(b.to_ascii_uppercase() - b'A'))
        })
        .collect::<Option<_>>()?;
    match columns[..] {
        [a] => Some(a),
        [a, b] => Some((a + 1) * 26 + b),
        _ => None,
    }
}

/// Matches `[A-Za-z]{1,2}` at `i` followed by `close`; returns (token end, after close).
fn letters_then(s: &[u8], i: usize, close: u8) -> Option<(usize, usize)> {
    let mut end = i;
    while end < s.len() && end - i < 2 && s[end].is_ascii_alphabetic() {
        end += 1;
    }
    (end > i && s.get(end) == Some(&close)).then_some((end, end + 1))
}

fn starts_with_ignore_case(s: &[u8], i: usize, prefix: &[u8]) -> bool {
    s.len() >= i + prefix.len() && s[i..i + prefix.len()].eq_ignore_ascii_case(prefix)
}

fn splice(s: &mut Vec<u8>, start: usize, end: usize, with: &str) {
    s.splice(start..end, with.bytes());
}

fn text(s: &[u8], start: usize, end: usize) -> &str {
    std::str::from_utf8(&s[start..end]).unwrap_or_default()
}

pub fn evaluate(equation: &str, bytes: &[u8]) -> Option<f64> {
    let mut expr = equation.trim().as_bytes().to_vec();
    if expr.is_empty() {
        return None;
    }

    // 1. INT16(hi:lo) -> ((Signed(hi)*256)+lo), one left-to-right pass.
    let mut i = 0;
    while i < expr.len() {
        if starts_with_ignore_case(&expr, i, b"INT16(")
            && let Some((hi_end, lo_start)) = letters_then(&expr, i + 6, b':')
            && let Some((lo_end, after)) = letters_then(&expr, lo_start, b')')
        {
            let replacement = format!(
                "((Signed({})*256)+{})",
                text(&expr, i + 6, hi_end),
                text(&expr, lo_start, lo_end)
            );
            splice(&mut expr, i, after, &replacement);
            i += replacement.len();
        } else {
            i += 1;
        }
    }

    // 2. {token:bit} -> 1 or 0. Rescans from the start after each substitution, as
    // the original does, so a substitution can complete an enclosing bit token.
    'bits: loop {
        for i in 0..expr.len() {
            if expr[i] != b'{' {
                continue;
            }
            let Some((token_end, digits_start)) = letters_then(&expr, i + 1, b':') else {
                continue;
            };
            let mut digits_end = digits_start;
            while digits_end < expr.len() && expr[digits_end].is_ascii_digit() {
                digits_end += 1;
            }
            if digits_end == digits_start || expr.get(digits_end) != Some(&b'}') {
                continue;
            }
            let index = byte_index(text(&expr, i + 1, token_end))?;
            let bit: u32 = text(&expr, digits_start, digits_end).parse().ok()?;
            if bit > 7 {
                return None;
            }
            let set = (bytes.get(index)? >> bit) & 1 == 1;
            splice(&mut expr, i, digits_end + 1, if set { "1" } else { "0" });
            continue 'bits;
        }
        break;
    }

    // 3. Boolean folding: !1/!0 until stable, then && -> *, || -> +.
    let mut folded = String::from_utf8(expr).ok()?;
    loop {
        let next = folded.replace("!1", "0").replace("!0", "1");
        if next == folded {
            break;
        }
        folded = next;
    }
    let mut expr = folded.replace("&&", "*").replace("||", "+").into_bytes();

    // 4. Signed(token) -> the byte as i8. Rescans like step 2.
    'signed: loop {
        for i in 0..expr.len() {
            if !starts_with_ignore_case(&expr, i, b"signed(") {
                continue;
            }
            let Some((token_end, after)) = letters_then(&expr, i + 7, b')') else {
                continue;
            };
            let index = byte_index(text(&expr, i + 7, token_end))?;
            let value = *bytes.get(index)? as i8;
            splice(&mut expr, i, after, &format!("({value})"));
            continue 'signed;
        }
        break;
    }

    // 5. Whole words of one or two ASCII letters (regex `\b[A-Za-z]{1,2}\b`) -> byte value.
    let is_word = |b: u8| b.is_ascii_alphanumeric() || b == b'_' || b >= 0x80;
    let mut out = Vec::with_capacity(expr.len());
    let mut i = 0;
    while i < expr.len() {
        if !is_word(expr[i]) {
            out.push(expr[i]);
            i += 1;
            continue;
        }
        let start = i;
        while i < expr.len() && is_word(expr[i]) {
            i += 1;
        }
        let word = &expr[start..i];
        if word.len() <= 2 && word.iter().all(u8::is_ascii_alphabetic) {
            let index = byte_index(text(&expr, start, i))?;
            out.extend(format!("({})", bytes.get(index)?).bytes());
        } else {
            out.extend_from_slice(word);
        }
    }

    let expr = String::from_utf8(out)
        .ok()?
        .replace("<<8", "*256")
        .replace("<<16", "*65536")
        .replace("<<32", "*4294967296")
        .replace("--", "+");
    Arithmetic::evaluate(&expr)
}

/// Recursive-descent evaluator for numbers, unary sign, `+ - * /` and parentheses.
/// `None` on syntax errors, trailing junk, division by zero or a non-finite result.
struct Arithmetic {
    source: Vec<char>,
    position: usize,
}

impl Arithmetic {
    fn evaluate(text: &str) -> Option<f64> {
        let mut parser = Arithmetic {
            source: text.chars().collect(),
            position: 0,
        };
        let value = parser.sum()?;
        parser.skip_whitespace();
        (parser.position == parser.source.len() && value.is_finite()).then_some(value)
    }

    fn peek(&self) -> Option<char> {
        self.source.get(self.position).copied()
    }

    fn skip_whitespace(&mut self) {
        while self.peek().is_some_and(char::is_whitespace) {
            self.position += 1;
        }
    }

    fn sum(&mut self) -> Option<f64> {
        let mut value = self.product()?;
        loop {
            self.skip_whitespace();
            let op = self.peek();
            if op != Some('+') && op != Some('-') {
                return Some(value);
            }
            self.position += 1;
            let rhs = self.product()?;
            value = if op == Some('+') {
                value + rhs
            } else {
                value - rhs
            };
        }
    }

    fn product(&mut self) -> Option<f64> {
        let mut value = self.factor()?;
        loop {
            self.skip_whitespace();
            let op = self.peek();
            if op != Some('*') && op != Some('/') {
                return Some(value);
            }
            self.position += 1;
            let rhs = self.factor()?;
            if op == Some('*') {
                value *= rhs;
            } else if rhs == 0.0 {
                return None;
            } else {
                value /= rhs;
            }
        }
    }

    fn factor(&mut self) -> Option<f64> {
        self.skip_whitespace();
        match self.peek()? {
            op @ ('+' | '-') => {
                self.position += 1;
                let value = self.factor()?;
                Some(if op == '-' { -value } else { value })
            }
            '(' => {
                self.position += 1;
                let value = self.sum()?;
                self.skip_whitespace();
                (self.peek()? == ')').then_some(())?;
                self.position += 1;
                Some(value)
            }
            _ => {
                let start = self.position;
                while self.peek().is_some_and(|c| c.is_ascii_digit() || c == '.') {
                    self.position += 1;
                }
                (self.position > start)
                    .then(|| self.source[start..self.position].iter().collect::<String>())?
                    .parse()
                    .ok()
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spreadsheet_columns() {
        assert_eq!(byte_index("a"), Some(0));
        assert_eq!(byte_index("Z"), Some(25));
        assert_eq!(byte_index("aa"), Some(26));
        assert_eq!(byte_index("ba"), Some(52));
        assert_eq!(byte_index("abc"), None);
        assert_eq!(byte_index(""), None);
    }

    #[test]
    fn equations() {
        let bytes = [0x01, 0x2C, 0xFF, 0x80];
        assert_eq!(evaluate("((A<<8)+B)*0.1", &bytes), Some(30.0));
        assert_eq!(evaluate("Signed(C)", &bytes), Some(-1.0));
        assert_eq!(evaluate("INT16(D:B)", &bytes), Some(-128.0 * 256.0 + 44.0));
        assert_eq!(evaluate("{a:0}", &bytes), Some(1.0));
        assert_eq!(evaluate("A/0", &bytes), None);
        assert_eq!(evaluate("E", &bytes), None);
        assert_eq!(evaluate("A+", &bytes), None);
    }
}
