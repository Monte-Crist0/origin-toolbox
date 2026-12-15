package io.github.montecrist0.toolbox;

import android.content.Context;

/** Resource ids by name: the plain-SDK build doesn't generate an R class. */
final class Res {
    private Res() {}

    static int drawable(Context c, String name) {
        int id = c.getResources().getIdentifier(name, "drawable", c.getPackageName());
        return id != 0 ? id : android.R.drawable.ic_menu_search;
    }
}
