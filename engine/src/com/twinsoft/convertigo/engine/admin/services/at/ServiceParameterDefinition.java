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

/**
 * An input of an admin service, as published in its OpenAPI description.
 * <p>
 * A name ending with <code>{i}</code> is an indexed parameter (<code>name_{i}</code> stands for
 * <code>name_0</code>, <code>name_1</code>, ...); a name ending with <code>*</code> is a prefix.
 */
@Retention(RetentionPolicy.RUNTIME)
public @interface ServiceParameterDefinition {
    String name();
    String description();

    Type type() default Type.STRING;

    In in() default In.FORM;

    boolean required() default false;

    /** The parameter can be repeated to pass several values. */
    boolean multiple() default false;

    /** The accepted values, when they are a closed list. */
    String[] values() default {};

    String example() default "";

    enum Type {
        STRING, BOOLEAN, INTEGER, NUMBER,
        /** a JSON value in a string */
        JSON,
        /** a date formatted as <code>yyyy-MM-dd HH:mm:ss,SSS</code> */
        DATE,
        /** an uploaded file */
        FILE,
        /** an XML document */
        XML
    }

    enum In {
        /** read with getParameter: query string or URL-encoded form body */
        FORM,
        /** query string only, for instance the options of a multipart upload */
        QUERY,
        HEADER,
        /** a part of a multipart/form-data body */
        MULTIPART,
        /** the whole request body */
        BODY
    }
}
