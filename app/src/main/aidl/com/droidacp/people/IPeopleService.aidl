// DroidACP's people link, as TabDesk's docs/people-link.md gives it. Both apps keep a copy.
package com.droidacp.people;

import com.droidacp.people.IPeopleCallback;

interface IPeopleService {
    /** Sends the whole state to callback now, and again after every change. A caller that isn't TabDesk gets a SecurityException. */
    void watch(IPeopleCallback callback);
    /** Stops sending to callback. */
    void unwatch(IPeopleCallback callback);
}
