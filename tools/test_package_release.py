"""配布用の補修ペイロード検査を、署名やビルドを行わずに検証する。"""
import gzip
import io
import unittest
import zipfile

from package_release import verify_payload


class PayloadTest(unittest.TestCase):
    dex = b'dex\n041\0' + bytes(range(256)) * 16

    def verify(self, compressed, extra=None, *, copies=1, compression=zipfile.ZIP_STORED):
        data = io.BytesIO()
        with zipfile.ZipFile(data, 'w') as archive:
            archive.writestr('classes.dex', b'main')
            for _ in range(copies):
                archive.writestr('assets/classes.dex.gzbin', compressed, compress_type=compression)
            if extra:
                archive.writestr(extra, self.dex)
        with zipfile.ZipFile(data) as archive:
            verify_payload(archive, self.dex)

    def test_accepts_only_exact_uncompressed_bytes(self):
        self.verify(gzip.compress(self.dex))
        with self.assertRaises(ValueError):
            self.verify(gzip.compress(self.dex + b'!'))
        with self.assertRaises((EOFError, OSError)):
            self.verify(gzip.compress(self.dex)[:-5])

    def test_requires_exactly_one_payload(self):
        compressed = gzip.compress(self.dex)
        with self.assertRaises(ValueError):
            self.verify(compressed, copies=0)
        with self.assertWarns(UserWarning), self.assertRaises(ValueError):
            self.verify(compressed, copies=2)

    def test_rejects_double_compression(self):
        with self.assertRaises(ValueError):
            self.verify(gzip.compress(self.dex), compression=zipfile.ZIP_DEFLATED)

    def test_rejects_leftovers_from_incremental_build(self):
        for old in ('classes.dex', 'classes.dex.gz', 'Apache-2.0.txt', 'KOTLIN-LICENSE.txt'):
            with self.subTest(old=old), self.assertRaises(ValueError):
                self.verify(gzip.compress(self.dex), 'assets/' + old)


if __name__ == '__main__':
    unittest.main()
