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

package com.twinsoft.convertigo.engine.admin.services.at;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;

@Retention(RetentionPolicy.RUNTIME)
public @interface ServiceDefinition {
    String name();
    Role[] roles();    
    ServiceParameterDefinition[] parameters();
    String returnValue();

    /** What the service does, for the OpenAPI description. */
    String description() default "";

    /** The response content type, when the base class of the service does not tell it. */
    String returnContentType() default "";
    boolean cloud_forbidden() default false;
    boolean allow_cors() default false;
    boolean admin() default true;

    /**
     * For a service of the studio package: still available when the web Studio is not enabled (web_studio), as
     * the administration console or the dashboard also uses it.
     */
    boolean available_without_web_studio() default false;
}
