""" Tests for the column-based algorithms.  Run from this directory: python3 -m unittest """

import importlib
import json
import unittest
from unittest import mock

import numpy as np

import api.utils as utils

class Request():
    """ Just enough of a falcon.Request to get the default arguments """
    def __init__(self, **params):
        self.params = params
    def has_param(self, name):
        return name in self.params
    def get_param(self, name):
        return self.params[name]
    get_param_as_bool = get_param_as_int = get_param_as_float = get_param

def run(module, cls, data, **params):
    algorithm = getattr(importlib.import_module('api.algorithms.'+module), cls)(mock.Mock())
    status, result = {}, {}
    algorithm.community_detection({**algorithm.get_args(Request(**params)), 'json_data': data}, status, result)
    return status, json.loads(utils.get_json_result(status, result))

DATA = {'columns': ['name', 'a', 'b', 'c'],
        'data': [['n1', '1', '2', '3'], ['n2', '4', None, '6'], ['n3', '7', '8', '9']]}

class FeatureTest(unittest.TestCase):
    def test_keeps_first_column_and_aligns_labels(self):
        labels, values = utils.get_features(DATA)
        self.assertEqual(labels, ['n1', 'n3'])
        self.assertEqual(values.tolist(), [[1, 2, 3], [7, 8, 9]])

    def test_bool_default(self):
        self.assertIs(utils.get_param_as_bool(Request(), 'metric', True), True)

class ErrorTest(unittest.TestCase):
    def test_message(self):
        for e in ("ValueError: n_neighbors: too big", "ValueError('n_neighbors: too big')", 'ValueError("n_neighbors: too big")'):
            self.assertEqual(utils.parse_sklearn_exception(e), 'n_neighbors: too big')
        self.assertEqual(utils.parse_sklearn_exception("ValueError('no separator')"), 'no separator')

class EmbeddingTest(unittest.TestCase):
    def check(self, module, cls, estimator):
        """ Check what we pass to the estimator, and that the results are for the right nodes """
        with mock.patch(estimator) as patched:
            fit = patched.return_value.fit_transform
            fit.return_value = np.array([[0.1, 0.2], [0.3, 0.4]])
            status, result = run(module, cls, DATA)
        self.assertEqual(status, {'status': 'done'})
        self.assertEqual(fit.call_args[0][0].tolist(), [[1, 2, 3], [7, 8, 9]])
        self.assertEqual(result['embedding'], [['Node', 'x', 'y'], ['n1', 0.1, 0.2], ['n3', 0.3, 0.4]])

    def test_isomap(self):
        self.check('isomap', 'IsoMapEmbedding', 'api.algorithms.isomap.Isomap')
    def test_lle(self):
        self.check('lle', 'LLE', 'api.algorithms.lle.LocallyLinearEmbedding')
    def test_mds(self):
        self.check('mds', 'MDS', 'sklearn.manifold.MDS')
    def test_spectral(self):
        self.check('spectral', 'SpectralEmbedding', 'sklearn.manifold.SpectralEmbedding')
    def test_tsne(self):
        self.check('tsne', 'TSNEREMOTE', 'api.algorithms.tsne.TSNE')
    def test_umap(self):
        self.check('umap', 'UMAP', 'umap.UMAP')

class DBScanTest(unittest.TestCase):
    # Two groups that only differ in the first column, and one outlier
    DATA = {'columns': ['name', 'a', 'b'],
            'data': [['n'+str(i), str(a), '0'] for i, a in enumerate([0, 0.1, 0.2, 9, 9.1, 9.2, 50])]}

    def test_clusters_are_lists_of_names(self):
        for scale in ({}, {'scale': True, 'eps': 0.1}):
            status, result = run('dbscan', 'DBScan', self.DATA, min_samples=3, **scale)
            self.assertEqual(status, {'status': 'done'})
            self.assertEqual(result['partitions'], [['n0', 'n1', 'n2'], ['n3', 'n4', 'n5']])

    def test_reports_errors(self):
        status, _ = run('dbscan', 'DBScan', self.DATA, eps=-1.0)
        self.assertEqual(status['status'], 'error')
        self.assertTrue(status['message'].startswith("The 'eps' parameter of DBSCAN"), status['message'])

    def test_precomputed_distances(self):
        edges = [['a', 'b', '0.1'], ['b', 'c', '0.1'], ['a', 'c', '0.1'], ['c', 'd', '5']]
        status, result = run('dbscan', 'DBScan', {'nodes': ['a', 'b', 'c', 'd'], 'edges': edges},
                             metric='precomputed', min_samples=3)
        self.assertEqual(status, {'status': 'done'})
        self.assertEqual(result['partitions'], [['a', 'b', 'c']])

if __name__ == '__main__':
    unittest.main()
