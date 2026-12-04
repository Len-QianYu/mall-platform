"""Database cleanup must refuse unowned data and preserve archived files."""
import json
from pathlib import Path
import unittest
from unittest.mock import MagicMock, patch

import benchmark_data


class CleanupTests(unittest.TestCase):
    database = 'mall_seckill_bench_012345abcdef'

    def run_cleanup(self, database, exists=True, owners=None):
        cursor = MagicMock()
        cursor.fetchone.return_value = (database,) if exists else None
        cursor.fetchall.return_value = owners if owners is not None else ((database,),)
        connection = MagicMock()
        connection.__enter__.return_value.cursor.return_value.__enter__.return_value = cursor
        with patch.object(Path, 'read_text', return_value=json.dumps({'database': database})), \
             patch.object(benchmark_data, 'connect', return_value=connection) as connect, \
             patch.object(Path, 'write_text') as write, patch.object(Path, 'unlink') as unlink:
            benchmark_data.cleanup(Path('archived-run/raw'))
            write.assert_not_called()
            unlink.assert_not_called()
        return cursor, connect

    def test_verified_owner_can_be_removed(self):
        cursor, _ = self.run_cleanup(self.database)
        self.assertEqual(cursor.execute.call_args.args, (f'DROP DATABASE `{self.database}`',))

    def test_business_database_is_refused_before_connecting(self):
        with patch.object(Path, 'read_text', return_value=json.dumps({'database': 'mall_platform'})), \
             patch.object(benchmark_data, 'connect') as connect:
            with self.assertRaises(ValueError):
                benchmark_data.cleanup(Path('archived-run/raw'))
            connect.assert_not_called()

    def test_wrong_owner_cannot_be_removed(self):
        cursor = MagicMock()
        cursor.fetchone.return_value = (self.database,)
        cursor.fetchall.return_value = (('another-database',),)
        connection = MagicMock()
        connection.__enter__.return_value.cursor.return_value.__enter__.return_value = cursor
        with patch.object(Path, 'read_text', return_value=json.dumps({'database': self.database})), \
             patch.object(benchmark_data, 'connect', return_value=connection):
            with self.assertRaises(ValueError):
                benchmark_data.cleanup(Path('archived-run/raw'))
        self.assertFalse(any('DROP DATABASE' in call.args[0] for call in cursor.execute.call_args_list))

    def test_already_removed_database_is_a_safe_repeat(self):
        cursor, _ = self.run_cleanup(self.database, exists=False)
        self.assertEqual(cursor.execute.call_count, 1)


if __name__ == '__main__':
    unittest.main()
