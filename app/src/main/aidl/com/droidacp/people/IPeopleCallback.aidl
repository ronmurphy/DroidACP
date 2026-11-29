// DroidACP's people link, as TabDesk's docs/people-link.md gives it. Both apps keep a copy.
package com.droidacp.people;

oneway interface IPeopleCallback {
    /** The whole state, as the JSON in docs/people-link.md's Part 2. */
    void onChanged(String json);
}
