package io.github.myapp.r2;

/**
 * 对象存储列表的图标：直接对应 drawable 资源（与原 R2App 一致）。
 */
final class R2Icons {

    private R2Icons() {
    }

    /** 按条目类型返回图标资源 id。 */
    static int forItem(R2Item item) {
        if (item.isDisk()) {
            return io.github.myapp.R.drawable.ic_storage_disk;
        }
        if (item.isFolder()) {
            return io.github.myapp.R.drawable.ic_storage_folder;
        }
        return io.github.myapp.R.drawable.ic_storage_file;
    }
}
