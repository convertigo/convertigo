/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR  A  PARTICULAR  PURPOSE.  See
 * the GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.beans.ngx.components;

import static org.junit.Assert.*;

import org.junit.Test;

public class MobileComponentStyleTest {
	/** the standard YAML gives LF on every system, an editor of Windows gives CRLF */
	@Test public void theUseRulesComeFirstWhateverTheLineEnds() {
		for (var end : new String[] { "\n", "\r\n", "\r" }) {
			var style = MobileComponent.cleanStyle(".a { color: red; }" + end + "@import 'b';" + end + "@use 'sass:math';");
			assertEquals("@use 'sass:math';,@import 'b';,.a { color: red; }", String.join(",", style.strip().split("\\R+")));
		}
	}

	@Test public void theOtherSeparatorsStayInTheirString() {
		for (var character : new String[] { "\u2028", "\u0085" }) {
			var style = ".a::before { content: 'x" + character + "y'; }";
			assertEquals(style, MobileComponent.cleanStyle(style).trim());
		}
	}
}
