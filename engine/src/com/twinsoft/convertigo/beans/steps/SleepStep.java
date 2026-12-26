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
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.beans.steps;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;

import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;

public class SleepStep extends Step {

	private static final long serialVersionUID = 2373281545608880428L;

	private long delay = 500;
	
	public SleepStep() {
		super();
	}
	
	
	@Override
	public SleepStep clone() throws CloneNotSupportedException {
		SleepStep clonedObject = (SleepStep)super.clone();
		return clonedObject;
	}


	@Override
	public SleepStep copy() throws CloneNotSupportedException {
		SleepStep copiedObject = (SleepStep)super.copy();
		return copiedObject;
	}


	public long getDelay() {
		return delay;
	}

	public void setDelay(long delay) {
		this.delay = delay;
	}

	/** The delay, that ends before the sequence is stopped by its response timeout. */
	static long getSleepTime(long delay, long responseTimeout) {
		// the engine stops a sequence after 60 seconds when its timeout is not positive
		long max = (responseTimeout > 0 ? responseTimeout : 60) * 1000 - 500;
		return Math.max(0, Math.min(delay, max));
	}

	@Override
	protected boolean stepExecute(Context javascriptContext, Scriptable scope) throws EngineException {
		if (isEnabled()) {
			if (super.stepExecute(javascriptContext, scope)) {
				try {
					long l = getSleepTime(delay, getSequence().getResponseTimeout());
					Engine.logBeans.debug("Step "+ getName() + " ("+executeTimeID+") sleeping for "+l+"ms ...");
					Thread.sleep(l);
					Engine.logBeans.debug("Step "+ getName() + " ("+executeTimeID+") ends sleep");
				} catch (InterruptedException e) {
					Engine.logBeans.debug("Step "+ getName() + " ("+executeTimeID+") has been interrupted");
				}
			}
			return true;
		}
		return false;
	}
	
	@Override
	public String toString() {
		return "Sleep(" + delay + ")";
	}


	@Override
	public String toJsString() {
		return "";
	}

}
