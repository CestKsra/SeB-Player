package android.net

/** Concrete Uri for JVM unit tests: the Android stub jar cannot
 *  Uri.parse, and dedupe logic never touches the Uri. Instances
 *  are created via Unsafe.allocateInstance (stub constructor
 *  throws), so no method here is ever really called. */
class FakeUri : Uri() {
    var fake: String? = null
    override fun isHierarchical() = true
    override fun isRelative() = false
    override fun getScheme(): String? = fake?.substringBefore(":", "file") ?: "file"
    override fun getSchemeSpecificPart(): String? = null
    override fun getEncodedSchemeSpecificPart(): String? = null
    override fun getAuthority(): String? = null
    override fun getEncodedAuthority(): String? = null
    override fun getUserInfo(): String? = null
    override fun getEncodedUserInfo(): String? = null
    override fun getHost(): String? = null
    override fun getPort() = -1
    override fun getPath(): String? = null
    override fun getEncodedPath(): String? = null
    override fun getQuery(): String? = null
    override fun getEncodedQuery(): String? = null
    override fun getFragment(): String? = null
    override fun getEncodedFragment(): String? = null
    override fun getPathSegments(): List<String> = emptyList()
    override fun getLastPathSegment(): String? = null
    override fun toString() = fake ?: "file:///fake"
    override fun buildUpon(): Builder = Builder()
    override fun describeContents() = 0
    override fun writeToParcel(dest: android.os.Parcel, flags: Int) {}
    override fun compareTo(other: Uri?) = 0
}
