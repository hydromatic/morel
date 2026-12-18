<!--
{% comment %}
Licensed to Julian Hyde under one or more contributor license
agreements.  See the NOTICE file distributed with this work
for additional information regarding copyright ownership.
Julian Hyde licenses this file to you under the Apache
License, Version 2.0 (the "License"); you may not use this
file except in compliance with the License.  You may obtain a
copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
either express or implied.  See the License for the specific
language governing permissions and limitations under the
License.
{% endcomment %}
-->

# Sys structure

[Up to index](index.md)

[//]: # (start:lib/sys)
The `Sys` structure provides functions for interacting with the Morel
execution environment, such as reading properties and managing the
environment.

## Synopsis

<pre>
val <a id='clearEnv' href="#clearEnv-impl">clearEnv</a> : unit -> unit
val <a id='colorSchemes' href="#colorSchemes-impl">colorSchemes</a> : unit -> {comment:string, constant:string, error:string, identifier:string, keyword:string, name:string, numeric:string, string:string, symbol:string, typeVar:string} list
val <a id='deduceColorScheme' href="#deduceColorScheme-impl">deduceColorScheme</a> : unit -> string
val <a id='env' href="#env-impl">env</a> : unit -> (string * string) list
val <a id='file' href="#file-impl">file</a> : {}
val <a id='parseTree' href="#parseTree-impl">parseTree</a> : string -> string
val <a id='plan' href="#plan-impl">plan</a> : unit -> string
val <a id='planEx' href="#planEx-impl">planEx</a> : string -> string
val <a id='planOf' href="#planOf-impl">planOf</a> : 'a -> string
val <a id='set' href="#set-impl">set</a> : string * 'a -> unit
val <a id='show' href="#show-impl">show</a> : string -> string
val <a id='showAll' href="#showAll-impl">showAll</a> : unit -> (string * string) list
val <a id='unset' href="#unset-impl">unset</a> : string -> unit
</pre>

<a id="clearEnv-impl"></a>
<h3><code>clearEnv</code></h3>

`clearEnv ()` restores the environment to the initial environment.

<a id="colorSchemes-impl"></a>
<h3><code>colorSchemes</code></h3>

`colorSchemes ()` returns the built-in syntax-highlighting color schemes. Each scheme is a
record whose `name` field is the scheme name and whose remaining fields
give the style of each token category.

<a id="deduceColorScheme-impl"></a>
<h3><code>deduceColorScheme</code></h3>

`deduceColorScheme ()` returns the name of the color scheme in effect for syntax highlighting:
the `colorScheme` property if it names a built-in scheme, otherwise the
scheme deduced from the terminal's background.

<a id="env-impl"></a>
<h3><code>env</code></h3>

`env ()` prints the environment.

<a id="file-impl"></a>
<h3><code>file</code></h3>

`file` is a view of the file system as a record. The fields of the record
depend on the files and directories under the configured directory.

<a id="parseTree-impl"></a>
<h3><code>parseTree</code></h3>

`parseTree s` parses `s` as a top-level Morel statement and returns a parenthesized
S-expression-style dump of the resulting abstract syntax tree. Useful for
testing parser behavior (e.g. operator precedence and attribute attachment)
from `.smli` scripts. Raises `Error` if the string does not parse.

Each node is `(kind child ...)`, where `kind` is the name of the node's
kind in camel case; for example, `Sys.parseTree "1 + f x"` returns
`"(plus (intLiteral 1) (apply (id f) (id x)))"`.

<a id="plan-impl"></a>
<h3><code>plan</code></h3>

`plan ()` prints the plan of the most recently executed expression.

<a id="planEx-impl"></a>
<h3><code>planEx</code></h3>

`planEx phase` re-plans the most recently executed expression and returns the Core
representation at the specified phase. The phase argument can be "0" (initial),
"-1" (final), or a specific pass number. A query prints as a relational tree,
one node per line, with the collection type of each node.

<a id="planOf-impl"></a>
<h3><code>planOf</code></h3>

`planOf e` returns the plan of the expression `e`, which is not evaluated. Unlike
`planEx`, which re-plans the previous statement, this takes the expression
itself, so that a query and its plan are one statement rather than two. A
query prints as a relational tree, one node per line, with the collection
type of each node.

<a id="set-impl"></a>
<h3><code>set</code></h3>

`set (property, value)` sets the value of `property` to `value`. (See [Properties](#properties) below.)

<a id="show-impl"></a>
<h3><code>show</code></h3>

`show property` returns the current value of `property`, as a string.
A property of option type gives `SOME v` or `NONE`, so
what is shown is a value that `set` would accept.

<a id="showAll-impl"></a>
<h3><code>showAll</code></h3>

`showAll ()` returns a list of all properties and their current
value, as a string.

<a id="unset-impl"></a>
<h3><code>unset</code></h3>

`unset property` clears the current the value of `property`.

[//]: # (end:lib/sys)
