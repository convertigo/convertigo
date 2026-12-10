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

package com.twinsoft.convertigo.eclipse.wizards.deploy;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Link;
import org.eclipse.swt.widgets.Listener;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.events.StudioEvent;
import com.twinsoft.convertigo.engine.events.StudioEventListener;


class ProjectDeployResultComposite extends Composite {
	private Label label = null;
	private Link link = null;
	
	ProjectDeployResultComposite(Composite parent, int style) {
		super(parent, style);
		initialize();
	}

	private void initialize() {
		GridLayout gl = new GridLayout(1, false);
		gl.verticalSpacing = 10;
		setLayout(gl);
		
		// wraps a long failure message to the width of the page
		label = new Label(this, SWT.WRAP);
		label.setText("");
		GridData labelData = new GridData(SWT.FILL, SWT.TOP, true, false);
		labelData.widthHint = 300;
		label.setLayoutData(labelData);

		link = new Link(this, SWT.NONE);
		link.setText("");
		link.addListener (SWT.Selection, new Listener () {
			public void handleEvent(Event event) {
				Engine.theApp.eventManager.dispatchEvent(new StudioEvent(StudioEvent.LINK_OPEN, event.text), StudioEventListener.class);
				org.eclipse.swt.program.Program.launch(event.text);
			}
		});
				
		link.setSize(330, 150);
	}

	/** Clears the result of a previous deployment, on the UI thread. */
	protected void reset() {
		if (!label.isDisposed()) {
			label.setText("");
			link.setText("");
			link.setVisible(false);
			requestLayout();
		}
	}

	protected void updateLabelText(String text) {
		getDisplay().asyncExec(new Runnable() {
			@Override
			public void run() {
				try {
					if (!label.isDisposed()) {
						if (text != null) {
							label.setText(text);
							link.setText("");
						}
						ProjectDeployResultComposite.this.requestLayout();
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		});
	}
	
	protected void updateLinkText(String text) {
		getDisplay().asyncExec(new Runnable() {
			@Override
			public void run() {
				try {
					if (!link.isDisposed()) {
						if (text != null) {
							label.setText("");
							link.setText(text);
						}
						link.setVisible(text != null && !text.isEmpty());
						ProjectDeployResultComposite.this.requestLayout();
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		});
	}
	
}
