package android.net;

import android.os.Parcel;

import java.util.Collections;
import java.util.List;

/**
 * Minimal concrete Uri for plain JVM unit tests.
 *
 * The android.jar used by unit tests is a stub where Uri.parse() returns null and
 * Uri has a package-private constructor, so tests create FakeUri instances instead.
 * Only identity/equality/string behaviour is needed by PendingShareStore tests.
 */
public class FakeUri extends Uri {

    private final String value;

    public FakeUri(String value) {
        super();
        this.value = value;
    }

    @Override
    public boolean isHierarchical() {
        return true;
    }

    @Override
    public boolean isRelative() {
        return false;
    }

    @Override
    public String getScheme() {
        return "content";
    }

    @Override
    public String getSchemeSpecificPart() {
        return value;
    }

    @Override
    public String getEncodedSchemeSpecificPart() {
        return value;
    }

    @Override
    public String getAuthority() {
        return "test";
    }

    @Override
    public String getEncodedAuthority() {
        return "test";
    }

    @Override
    public String getUserInfo() {
        return null;
    }

    @Override
    public String getEncodedUserInfo() {
        return null;
    }

    @Override
    public String getHost() {
        return "test";
    }

    @Override
    public int getPort() {
        return -1;
    }

    @Override
    public String getPath() {
        return "/" + value;
    }

    @Override
    public String getEncodedPath() {
        return getPath();
    }

    @Override
    public String getQuery() {
        return null;
    }

    @Override
    public String getEncodedQuery() {
        return null;
    }

    @Override
    public String getFragment() {
        return null;
    }

    @Override
    public String getEncodedFragment() {
        return null;
    }

    @Override
    public List<String> getPathSegments() {
        return Collections.singletonList(value);
    }

    @Override
    public String getLastPathSegment() {
        return value;
    }

    @Override
    public String toString() {
        return "content://test/" + value;
    }

    @Override
    public Uri.Builder buildUpon() {
        return null;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FakeUri && value.equals(((FakeUri) o).value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public int compareTo(Uri other) {
        return toString().compareTo(String.valueOf(other));
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
    }

    @Override
    public int describeContents() {
        return 0;
    }
}
